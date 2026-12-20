#!/usr/bin/env python3
"""Uploads one signed version from build/local-repo to https://maven.ghuri.org (the Cloudflare R2 bucket ghuri-maven).

Run by .github/workflows/release.yml, after the owner approved the release (docs/releasing.md). Only Python's standard
library, so the job that holds the bucket's key installs nothing.

    R2_MAVEN_ACCESS_KEY_ID=... R2_MAVEN_SECRET_ACCESS_KEY=... scripts/publish-to-maven.py 0.5.0

What it keeps to:
- A published version never changes. Every file already in the bucket is compared first; one different file stops the
  upload before anything is written. Files are written with `If-None-Match: *`, so the bucket itself refuses to replace
  one. Identical files are skipped, so a stopped upload can be finished by running it again with the same files.
- The lists of versions (maven-metadata.xml) are written last, only ever with the new version added to them.
- The public address is asked for nothing before the upload: Cloudflare keeps a "not found" for a .jar for minutes, and
  apps would get it. Afterwards every file is downloaded from there and compared.
"""
import argparse
import datetime
import hashlib
import hmac
import http.client
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ENDPOINT = "https://e736213277fe45deff0e20818280a8f1.r2.cloudflarestorage.com"
BUCKET = "ghuri-maven"
PUBLIC_URL = "https://maven.ghuri.org"
GROUP = "org/ghuri"
ARTIFACTS = ("ai-chat", "ai-chat-android", "ai-chat-jvm", "ai-chat-iosarm64", "ai-chat-iossimulatorarm64", "ai-chat-compose")

VERSION_CACHE = "public, max-age=31536000, immutable"
LIST_CACHE = "public, max-age=60"
CONTENT_TYPES = {
    ".pom": "application/xml", ".xml": "application/xml",
    ".module": "application/json", ".json": "application/json",
    ".jar": "application/java-archive", ".aar": "application/java-archive", ".klib": "application/java-archive",
    ".md5": "text/plain", ".sha1": "text/plain", ".asc": "text/plain",
}
CHECKSUMS = (".md5", ".sha1")
# Cloudflare answers 403 to Python's own name.
USER_AGENT = "ghuri-ai-mobile-release"


class Stop(Exception):
    """The release must not go on; the message says why."""


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def authorization(method, host, path, query, headers, body_hash, key_id, secret, amz_date, region):
    """AWS Signature Version 4 for S3. `headers` (lower-case names) are all signed; `query` is already encoded."""
    signed = {"host": host, **headers}
    names = ";".join(sorted(signed))
    request = "\n".join(
        [method, path, query, *(f"{n}:{signed[n].strip()}" for n in sorted(signed)), "", names, body_hash])
    scope = f"{amz_date[:8]}/{region}/s3/aws4_request"
    to_sign = "\n".join(["AWS4-HMAC-SHA256", amz_date, scope, sha256(request.encode())])
    key = ("AWS4" + secret).encode()
    for part in (amz_date[:8], region, "s3", "aws4_request"):
        key = hmac.new(key, part.encode(), hashlib.sha256).digest()
    signature = hmac.new(key, to_sign.encode(), hashlib.sha256).hexdigest()
    return f"AWS4-HMAC-SHA256 Credential={key_id}/{scope},SignedHeaders={names},Signature={signature}"


class Bucket:
    """The four S3 calls a release needs. Network errors, 429 and 5xx are tried again."""

    def __init__(self, endpoint, bucket, key_id, secret, region="auto", retry_delays=(1, 3, 10)):
        url = urllib.parse.urlsplit(endpoint)
        self.secure, self.host, self.bucket = url.scheme == "https", url.netloc, bucket
        self.key_id, self.secret, self.region, self.retry_delays = key_id, secret, region, retry_delays

    def _send(self, method, path, query, headers, body):
        amz_date = datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%M%SZ")
        body_hash = sha256(body)
        headers = {**headers, "x-amz-content-sha256": body_hash, "x-amz-date": amz_date}
        auth = authorization(method, self.host, path, query, headers, body_hash, self.key_id, self.secret, amz_date, self.region)
        connect = http.client.HTTPSConnection if self.secure else http.client.HTTPConnection
        connection = connect(self.host, timeout=60)
        try:
            connection.request(method, f"{path}?{query}" if query else path, body=body or None,
                               headers={**headers, "Authorization": auth, "User-Agent": USER_AGENT})
            response = connection.getresponse()
            return response.status, response.headers, response.read()
        finally:
            connection.close()

    def call(self, method, key="", query="", headers=None, body=b"", expect=(200,)):
        path = f"/{self.bucket}" + (f"/{key}" if key else "")
        for delay in (*self.retry_delays, None):
            try:
                status, answer, data = self._send(method, path, query, headers or {}, body)
                problem = f"HTTP {status} {data[:300].decode(errors='replace')}"
            except (OSError, http.client.HTTPException) as error:
                status, problem = None, f"{type(error).__name__}: {error}"
            if status in expect:
                return status, answer, data
            if delay is None or not (status is None or status == 429 or status >= 500):
                raise Stop(f"{method} {path} in the bucket failed: {problem}")
            time.sleep(delay)

    def list(self, prefix):
        keys, token = [], None
        while True:
            params = {"list-type": "2", "prefix": prefix, **({"continuation-token": token} if token else {})}
            query = "&".join(f"{k}={urllib.parse.quote(v, safe='-_.~')}" for k, v in sorted(params.items()))
            root = ET.fromstring(self.call("GET", query=query)[2])
            keys += [e.text for e in root.iterfind("{*}Contents/{*}Key")]
            token = root.findtext("{*}NextContinuationToken")
            if root.findtext("{*}IsTruncated") != "true":
                return keys
            if not token:
                raise Stop("The bucket's list of files is cut short and cannot be continued")

    def get(self, key):
        """(content, etag), or (None, None) when there is no such file."""
        status, headers, data = self.call("GET", key, expect=(200, 404))
        if status == 404 and b"NoSuchBucket" in data:
            raise Stop(f"There is no bucket {self.bucket}")
        return (data, headers["ETag"]) if status == 200 else (None, None)

    def put(self, key, data, cache, condition):
        """True when written, False when the condition (If-None-Match or If-Match) did not hold."""
        headers = {"content-type": CONTENT_TYPES[Path(key).suffix], "cache-control": cache, **condition}
        return self.call("PUT", key, headers=headers, body=data, expect=(200, 409, 412))[0] == 200


def version_files(repo, version):
    """{key: content} of the version's files, entry files (.module, .pom) last. Stops on anything unexpected."""
    files = {}
    for artifact in ARTIFACTS:
        folder = repo / GROUP / artifact / version
        if not folder.is_dir():
            raise Stop(f"{folder} is missing")
        for path in folder.iterdir():
            name = path.name
            if name.endswith((".sha256", ".sha512")) or (".asc." in name):
                continue  # optional: Gradle and Maven use .md5 and .sha1, and the .module file has its own checksums
            if path.suffix not in CONTENT_TYPES or not re.fullmatch(r"[A-Za-z0-9._-]+", name):
                raise Stop(f"{path} is not a kind of file a release has")
            files[f"{GROUP}/{artifact}/{version}/{name}"] = path.read_bytes()
        if f"{GROUP}/{artifact}/{version}/{artifact}-{version}.pom" not in files:
            raise Stop(f"{folder} has no .pom")
    for key, data in files.items():
        if key.endswith((*CHECKSUMS, ".asc")):
            continue
        if not files.get(key + ".asc"):
            raise Stop(f"{key} has no signature")
        for suffix in CHECKSUMS:
            if files.get(key + suffix, b"").decode().strip() != hashlib.new(suffix[1:], data).hexdigest():
                raise Stop(f"{key}{suffix} is missing or wrong")
    # An app asks for .module and .pom first: while they are missing it sees "no such version", never half of one.
    return dict(sorted(files.items(), key=lambda item: (".module" in item[0] or ".pom" in item[0], item[0])))


def version_order(version):
    """Sorts as semantic versioning does: 0.9.0 < 0.10.0-beta.2 < 0.10.0-beta.10 < 0.10.0."""
    core, _, pre = version.partition("-")
    parts = tuple((0, int(p), "") if p.isdigit() else (1, 0, p) for p in pre.split("."))
    return tuple(int(p) for p in core.split(".")), not pre, parts


def add_version(current, artifact, version, now):
    """The maven-metadata.xml with `version` added to `current` (None: there is none yet)."""
    versions = []
    if current is not None:
        try:
            root = ET.fromstring(current)
            versions = [v.text.strip() for v in root.iterfind("versioning/versions/version")]
            if root.findtext("artifactId") != artifact or not versions:
                raise ValueError("it is another library's, or lists nothing")
            for known in versions:
                version_order(known)
        except (ET.ParseError, ValueError, AttributeError) as error:
            raise Stop(f"The bucket's maven-metadata.xml of {artifact} cannot be read: {error}") from None
    if version in versions:
        return current
    # In its place, so finishing an older release never makes it the latest.
    place = next((i for i, known in enumerate(versions) if version_order(known) > version_order(version)), len(versions))
    versions.insert(place, version)
    latest = max(versions, key=version_order)
    lines = ['<?xml version="1.0" encoding="UTF-8"?>', "<metadata>", "  <groupId>org.ghuri</groupId>",
             f"  <artifactId>{artifact}</artifactId>", "  <versioning>", f"    <latest>{latest}</latest>",
             f"    <release>{latest}</release>", "    <versions>", *(f"      <version>{v}</version>" for v in versions),
             "    </versions>", f"    <lastUpdated>{now:%Y%m%d%H%M%S}</lastUpdated>", "  </versioning>", "</metadata>", ""]
    return "\n".join(lines).encode()


def compare(bucket, files, version):
    """The keys that are not in the bucket yet. Stops when one that is there differs."""
    there = []
    for artifact in ARTIFACTS:
        there += bucket.list(f"{GROUP}/{artifact}/{version}/")
    unknown = [key for key in there if key not in files]
    if unknown:
        raise Stop(f"Version {version} is already in the bucket with files this release does not have: {', '.join(unknown)}")
    with ThreadPoolExecutor(8) as pool:
        contents = pool.map(lambda key: bucket.get(key)[0], there)
        different = [key for key, data in zip(there, contents) if data != files[key]]
    if different:
        raise Stop(f"Version {version} is already in the bucket with other content, and a published version never "
                   f"changes. Different: {', '.join(different)}")
    return [key for key in files if key not in set(there)]


def put_version_file(bucket, key, data):
    if bucket.put(key, data, VERSION_CACHE, {"if-none-match": "*"}):
        return
    # Refused because it is there: our own write whose answer was lost, or another upload's.
    if bucket.get(key)[0] != data:
        raise Stop(f"{key} appeared in the bucket with other content during this upload")


def put_list_file(bucket, key, make):
    """Writes make(content in the bucket), and only over the content it was made from."""
    for _ in range(5):
        current, etag = bucket.get(key)
        wanted = make(current)
        if current == wanted:
            return wanted
        if bucket.put(key, wanted, LIST_CACHE, {"if-match": etag} if etag else {"if-none-match": "*"}):
            return wanted
        time.sleep(1)  # changed in between: read it again
    raise Stop(f"{key} keeps changing in the bucket; is another release running?")


def fetch_public(url):
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return response.read(), None
    except (OSError, http.client.HTTPException) as error:
        return None, str(error)


def check_public(public_url, expected, patience, pause):
    """Downloads every file from the public address until all have the right SHA-256, or `patience` seconds are over."""
    deadline, left = time.monotonic() + patience, dict(expected)
    while True:
        wrong = {}
        with ThreadPoolExecutor(8) as pool:
            for key, (data, error) in zip(left, pool.map(lambda key: fetch_public(f"{public_url}/{key}"), left)):
                if data is None or sha256(data) != sha256(left[key]):
                    wrong[key] = error or "other content"
        if not wrong:
            return
        left = {key: left[key] for key in wrong}
        if time.monotonic() + pause > deadline:
            listed = "\n".join(f"  {key}: {why}" for key, why in wrong.items())
            raise Stop(f"Everything is uploaded, but {public_url} does not serve it correctly yet:\n{listed}\n"
                       "Run this again with the same files: it uploads nothing twice and checks again.")
        print(f"{len(wrong)} files are not right on the public address yet; trying again in {pause} s", flush=True)
        time.sleep(pause)


def publish(bucket, repo, version, public_url, patience=300, pause=15):
    if not re.fullmatch(r"\d+\.\d+\.\d+(-[0-9A-Za-z.-]+)?", version) or version.endswith("-SNAPSHOT"):
        raise Stop(f"{version} is not a version to release")
    files = version_files(repo, version)
    now = datetime.datetime.now(datetime.timezone.utc)

    # Everything that can say no comes first; nothing is written until all of it passed.
    missing = compare(bucket, files, version)
    for artifact in ARTIFACTS:
        add_version(bucket.get(f"{GROUP}/{artifact}/maven-metadata.xml")[0], artifact, version, now)
    print(f"{version}: {len(files)} files, {len(files) - len(missing)} already in the bucket and identical", flush=True)

    for key in missing:
        put_version_file(bucket, key, files[key])
        print(f"uploaded  {key}", flush=True)

    expected = dict(files)
    for artifact in ARTIFACTS:
        key = f"{GROUP}/{artifact}/maven-metadata.xml"
        data = put_list_file(bucket, key, lambda current, a=artifact: add_version(current, a, version, now))
        expected[key] = data
        for suffix in CHECKSUMS:
            checksum = hashlib.new(suffix[1:], data).hexdigest().encode()
            expected[key + suffix] = put_list_file(bucket, key + suffix, lambda _, c=checksum: c)
        print(f"listed    {key}", flush=True)

    check_public(public_url, expected, patience, pause)
    print(f"ok  {version} is on {public_url}: {len(expected)} files downloaded, every checksum right")


def main():
    parser = argparse.ArgumentParser(description="Upload one signed version from build/local-repo to maven.ghuri.org.")
    parser.add_argument("version")
    parser.add_argument("--repo", type=Path, default=Path("build/local-repo"))
    # For trying it against a local S3 server.
    parser.add_argument("--endpoint", default=ENDPOINT)
    parser.add_argument("--bucket", default=BUCKET)
    parser.add_argument("--public-url", default=PUBLIC_URL)
    options = parser.parse_args()
    names = ("R2_MAVEN_ACCESS_KEY_ID", "R2_MAVEN_SECRET_ACCESS_KEY")
    missing = [name for name in names if not os.environ.get(name)]
    try:
        if missing:
            raise Stop(f"Missing: {', '.join(missing)} (docs/releasing.md, 'Once')")
        bucket = Bucket(options.endpoint, options.bucket, *(os.environ[name] for name in names))
        publish(bucket, options.repo, options.version, options.public_url)
    except Stop as stop:
        print(f"::error::{str(stop).splitlines()[0]}")
        sys.exit(str(stop))


if __name__ == "__main__":
    main()
