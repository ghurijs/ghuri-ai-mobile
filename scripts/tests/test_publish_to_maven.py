"""Tests of scripts/publish-to-maven.py against a small S3 server on this machine: no network, no real key.

    python3 -m unittest discover -s scripts/tests
"""
import contextlib
import hashlib
import importlib.util
import io
import re
import tempfile
import threading
import unittest
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

spec = importlib.util.spec_from_file_location("publish_to_maven", Path(__file__).parent.parent / "publish-to-maven.py")
maven = importlib.util.module_from_spec(spec)
spec.loader.exec_module(maven)

KEY_ID, SECRET, BUCKET = "test-key-id", "test-secret", "test-bucket"


class FakeS3(ThreadingHTTPServer):
    """S3 at /test-bucket/…, and the public address at /public/… with the same files."""

    daemon_threads = True
    request_queue_size = 128  # the script opens several connections at once

    def __init__(self):
        super().__init__(("127.0.0.1", 0), Handler)
        self.files = {}  # key: (content, headers)
        self.log = []  # (method, key, status), S3 and public alike; public keys start with "public:"
        self.stop_after = None  # refuse every write after this many
        self.lose_answers = 0  # do this many writes, but answer 500
        self.public_failures = {}  # key: how many times the public address answers 404
        self.before_write = None
        self.lock = threading.Lock()
        self.url = f"http://127.0.0.1:{self.server_port}"
        threading.Thread(target=self.serve_forever, kwargs={"poll_interval": 0.01}, daemon=True).start()

    def written(self):
        return [key for method, key, status in self.log if method == "PUT" and status == 200]


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    disable_nagle_algorithm = True  # answers at once, so the tests take seconds

    def log_message(self, *args):
        pass

    def answer(self, key, status, body=b"", headers=None):
        self.server.log.append((self.command, key, status))
        self.send_response(status)
        for name, value in {**(headers or {}), "Content-Length": str(len(body))}.items():
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(body)

    def signature_is_right(self, path, query, body):
        sent = self.headers.get("Authorization", "")
        names = re.search("SignedHeaders=([^,]+)", sent)
        if not names or self.headers["x-amz-content-sha256"] != hashlib.sha256(body).hexdigest():
            return False
        signed = {n: self.headers[n] for n in names[1].split(";") if n != "host"}
        return sent == maven.authorization(self.command, self.headers["Host"], path, query, signed,
                                           hashlib.sha256(body).hexdigest(), KEY_ID, SECRET, self.headers["x-amz-date"], "auto")

    def handle_request(self):
        server = self.server
        path, _, query = self.path.partition("?")
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        if path.startswith("/public/"):
            key = path.removeprefix("/public/")
            if server.public_failures.get(key, 0) > 0:
                server.public_failures[key] -= 1
                return self.answer("public:" + key, 404)
            content = server.files.get(key)
            return self.answer("public:" + key, 200 if content else 404, content[0] if content else b"")
        if not self.signature_is_right(path, query, body):
            return self.answer(path, 403, b"<Code>SignatureDoesNotMatch</Code>")
        key = path.removeprefix(f"/{BUCKET}").removeprefix("/")
        if self.command == "GET" and not key:
            return self.list_files(dict(urllib.parse.parse_qsl(query)))
        if self.command == "GET":
            if key not in server.files:
                return self.answer(key, 404, b"<Code>NoSuchKey</Code>")
            content = server.files[key][0]
            return self.answer(key, 200, content, {"ETag": etag(content)})
        if server.before_write:
            server.before_write(key)
        if server.stop_after is not None and len(server.written()) >= server.stop_after:
            return self.answer(key, 403, b"<Code>AccessDenied</Code>")
        with server.lock:
            there = server.files.get(key)
            if self.headers.get("If-None-Match") == "*" and there:
                return self.answer(key, 412)
            if self.headers.get("If-Match") and (not there or etag(there[0]) != self.headers["If-Match"]):
                return self.answer(key, 412)
            server.files[key] = (body, dict(self.headers))
        if server.lose_answers:
            server.lose_answers -= 1
            return self.answer(key, 500)
        self.answer(key, 200)

    def list_files(self, query):
        keys = sorted(k for k in self.server.files if k.startswith(query["prefix"]))
        start = int(query.get("continuation-token", 0))
        page, more = keys[start:start + 5], start + 5 < len(keys)  # small pages, so every run reads more than one
        xml = "".join(f"<Contents><Key>{k}</Key></Contents>" for k in page)
        xml += f"<IsTruncated>{str(more).lower()}</IsTruncated>"
        xml += f"<NextContinuationToken>{start + 5}</NextContinuationToken>" if more else ""
        self.answer("", 200, f'<ListBucketResult xmlns="http://s3.amazonaws.com/doc/2006-03-01/">{xml}</ListBucketResult>'.encode())

    do_GET = do_PUT = handle_request


def etag(content):
    return f'"{hashlib.md5(content).hexdigest()}"'


def make_release(repo, version, salt=""):
    """The six libraries with the kinds of files Gradle writes, its optional checksums included."""
    main = {"ai-chat-android": ".aar", "ai-chat-compose": ".aar", "ai-chat-iosarm64": ".klib", "ai-chat-iossimulatorarm64": ".klib"}
    for artifact in maven.ARTIFACTS:
        folder = repo / "org/ghuri" / artifact / version
        folder.mkdir(parents=True)
        for suffix in (".pom", ".module", "-sources.jar", "-javadoc.jar", main.get(artifact, ".jar")):
            content = f"{artifact} {version} {suffix} {salt}".encode()
            for name, data in ((suffix, content), (suffix + ".asc", b"signature of " + content)):
                (folder / f"{artifact}-{version}{name}").write_bytes(data)
                for kind in ("md5", "sha1", "sha256", "sha512"):
                    (folder / f"{artifact}-{version}{name}.{kind}").write_text(hashlib.new(kind, data).hexdigest())


class PublishTest(unittest.TestCase):
    def setUp(self):
        self.s3 = FakeS3()
        self.addCleanup(self.s3.server_close)
        self.addCleanup(self.s3.shutdown)
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.repo = self.release("0.4.0")

    def release(self, version, salt=""):
        repo = self.folder / f"{version}{salt}"
        make_release(repo, version, salt)
        return repo

    def publish(self, version="0.4.0", repo=None, secret=SECRET, patience=2):
        bucket = maven.Bucket(self.s3.url, BUCKET, KEY_ID, secret, retry_delays=(0, 0))
        with contextlib.redirect_stdout(io.StringIO()):
            maven.publish(bucket, repo or self.repo, version, self.s3.url + "/public", patience=patience, pause=0.01)

    def assert_stops_before_writing(self, message, *args, **kwargs):
        before = dict(self.s3.files)
        self.s3.log.clear()
        with self.assertRaisesRegex(maven.Stop, message):
            self.publish(*args, **kwargs)
        self.assertEqual([m for m, _, _ in self.s3.log if m != "GET"], [])
        self.assertEqual([k for _, k, _ in self.s3.log if k.startswith("public:")], [])
        self.assertEqual(self.s3.files, before)

    def metadata(self, artifact="ai-chat"):
        return self.s3.files[f"org/ghuri/{artifact}/maven-metadata.xml"][0].decode()

    def versions(self, artifact="ai-chat"):
        return re.findall("<version>(.*?)</version>", self.metadata(artifact))

    def test_first_upload(self):
        self.publish()
        # 6 libraries x 5 files x (file, md5, sha1, asc), and 6 lists x (xml, md5, sha1)
        self.assertEqual(len(self.s3.files), 6 * 5 * 4 + 6 * 3)
        self.assertFalse([k for k in self.s3.files if k.endswith((".sha256", ".sha512")) or ".asc." in k])
        for artifact in maven.ARTIFACTS:
            self.assertEqual(self.versions(artifact), ["0.4.0"])
            key = f"org/ghuri/{artifact}/maven-metadata.xml"
            for kind in ("md5", "sha1"):
                self.assertEqual(self.s3.files[f"{key}.{kind}"][0].decode(),
                                 hashlib.new(kind, self.s3.files[key][0]).hexdigest())

    def test_headers(self):
        self.publish()
        types = {".pom": "application/xml", ".xml": "application/xml", ".module": "application/json",
                 ".jar": "application/java-archive", ".aar": "application/java-archive", ".klib": "application/java-archive",
                 ".md5": "text/plain", ".sha1": "text/plain", ".asc": "text/plain"}
        for key, (_, headers) in self.s3.files.items():
            headers = {name.lower(): value for name, value in headers.items()}
            self.assertEqual(headers["content-type"], types[Path(key).suffix], key)
            is_list = "maven-metadata" in key
            self.assertEqual(headers["cache-control"],
                             "public, max-age=60" if is_list else "public, max-age=31536000, immutable", key)
            self.assertEqual(headers.get("if-none-match"), "*", key)

    def test_order(self):
        self.publish()
        written = self.s3.written()
        lists = ["maven-metadata" in key for key in written]
        self.assertEqual(lists, sorted(lists), "the lists of versions are written last")
        entries = [".pom" in key or ".module" in key for key in written if "maven-metadata" not in key]
        self.assertEqual(entries, sorted(entries), ".module and .pom are written after the files they name")
        public = [key.startswith("public:") for _, key, _ in self.s3.log]
        self.assertEqual(public, sorted(public), "the public address is asked only after the upload")
        self.assertEqual({k for _, k, _ in self.s3.log if k.startswith("public:")}, {f"public:{k}" for k in self.s3.files})

    def test_same_again_writes_nothing(self):
        self.publish()
        before = dict(self.s3.files)
        self.s3.log.clear()
        self.publish()
        self.assertEqual(self.s3.written(), [])
        self.assertEqual(self.s3.files, before)

    def test_stopped_upload_is_finished(self):
        total = 6 * 5 * 4 + 6 * 3
        for stop_after in (1, 60, 119, 120, 121, 130, total - 1):  # in the files, between them and the lists, in the lists
            with self.subTest(stop_after=stop_after):
                self.s3.files.clear()
                self.s3.log.clear()
                self.s3.stop_after = stop_after
                with self.assertRaisesRegex(maven.Stop, "AccessDenied"):
                    self.publish()
                self.assertEqual(len(self.s3.files), stop_after)
                self.s3.stop_after = None
                self.s3.log.clear()
                self.publish()
                self.assertEqual(len(self.s3.written()), total - stop_after)
                self.assertEqual(len(self.s3.files), total)

    def test_other_content_under_a_published_version(self):
        self.publish()
        self.assert_stops_before_writing("never changes", repo=self.release("0.4.0", "rebuilt"))

    def test_one_different_file_in_a_stopped_upload(self):
        self.s3.stop_after = 40
        with self.assertRaises(maven.Stop):
            self.publish()
        self.s3.stop_after = None
        changed = self.s3.written()[-1]
        self.s3.files[changed] = (b"something else", {})
        self.assert_stops_before_writing(re.escape(changed))

    def test_unknown_file_under_the_version(self):
        self.s3.files["org/ghuri/ai-chat/0.4.0/ai-chat-0.4.0-extra.jar"] = (b"x", {})
        self.assert_stops_before_writing("ai-chat-0.4.0-extra.jar")

    def test_another_upload_at_the_same_time(self):
        def other(key):
            if key.endswith("ai-chat-jvm-0.4.0.jar"):
                self.s3.files[key] = (b"another build", {})
        self.s3.before_write = other
        with self.assertRaisesRegex(maven.Stop, "during this upload"):
            self.publish()
        self.assertEqual(self.s3.files["org/ghuri/ai-chat-jvm/0.4.0/ai-chat-jvm-0.4.0.jar"][0], b"another build")
        self.assertFalse([k for k in self.s3.files if "maven-metadata" in k])

    def test_lost_answers_are_tried_again(self):
        self.s3.lose_answers = 2
        self.publish()
        self.assertEqual(self.versions(), ["0.4.0"])

    def test_versions_are_added(self):
        self.publish()
        self.publish("0.10.0", self.release("0.10.0"))
        self.assertEqual(self.versions("ai-chat-compose"), ["0.4.0", "0.10.0"])
        self.publish("0.9.1", self.release("0.9.1"))  # an older one later: in its place, and not the latest
        self.assertEqual(self.versions(), ["0.4.0", "0.9.1", "0.10.0"])
        self.assertIn("<latest>0.10.0</latest>", self.metadata())
        self.assertIn("<release>0.10.0</release>", self.metadata())

    def test_a_version_added_at_the_same_time_is_kept(self):
        self.publish()
        key = "org/ghuri/ai-chat/maven-metadata.xml"

        def other(written):
            if written == key:
                self.s3.before_write = None
                self.s3.files[key] = (self.metadata().replace("</versions>", "<version>0.4.1</version></versions>").encode(), {})
        self.s3.before_write = other
        self.publish("0.5.0", self.release("0.5.0"))
        self.assertEqual(self.versions(), ["0.4.0", "0.4.1", "0.5.0"])

    def test_unreadable_list_of_versions(self):
        for content in (b"<metadata", b"<metadata/>", b"", b"<metadata><artifactId>other</artifactId></metadata>"):
            with self.subTest(content=content):
                self.s3.files = {"org/ghuri/ai-chat-jvm/maven-metadata.xml": (content, {})}
                self.assert_stops_before_writing("cannot be read")

    def test_public_address_is_slow(self):
        key = "org/ghuri/ai-chat/0.4.0/ai-chat-0.4.0.jar"
        self.s3.public_failures = {key: 3}
        self.publish()
        asked = [k for _, k, _ in self.s3.log if k.startswith("public:")]
        self.assertEqual(asked.count("public:" + key), 4)
        self.assertEqual(len(asked), len(self.s3.files) + 3, "only the wrong files are asked again")

    def test_public_address_stays_wrong(self):
        self.s3.public_failures = {"org/ghuri/ai-chat/0.4.0/ai-chat-0.4.0.jar": 10 ** 9}
        with self.assertRaisesRegex(maven.Stop, r"(?s)Everything is uploaded.*ai-chat-0.4.0.jar"):
            self.publish(patience=0.05)

    def test_a_wrong_key(self):
        self.assert_stops_before_writing("SignatureDoesNotMatch", secret="wrong")

    def test_bad_local_files(self):
        folder = "org/ghuri/ai-chat/0.4.0/ai-chat-0.4.0"
        cases = {"has no signature": lambda repo: (repo / f"{folder}.jar.asc").unlink(),
                 "md5 is missing or wrong": lambda repo: (repo / f"{folder}.pom").write_text("damaged"),
                 "not a kind of file": lambda repo: (repo / f"{folder}.txt").write_text("notes"),
                 "has no .pom": lambda repo: (repo / f"{folder}.pom").unlink()}
        for number, (message, damage) in enumerate(cases.items()):
            with self.subTest(message):
                repo = self.release("0.4.0", f"bad{number}")
                damage(repo)
                self.assert_stops_before_writing(message, repo=repo)

    def test_versions_never_released(self):
        for version in ("0.5.0-SNAPSHOT", "main", "v0.5.0", "../0.5.0", ""):
            with self.subTest(version):
                self.assert_stops_before_writing("not a version to release", version)


class SignatureTest(unittest.TestCase):
    """The two examples in AWS's own documentation ("Authenticating Requests: Using the Authorization Header"), with
    its published example key."""

    HOST, DATE = "examplebucket.s3.amazonaws.com", "20130524T000000Z"
    KEY = ("AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY")

    def signature(self, method, path, headers, body):
        body_hash = hashlib.sha256(body).hexdigest()
        headers = {**headers, "x-amz-content-sha256": body_hash, "x-amz-date": self.DATE}
        return maven.authorization(method, self.HOST, path, "", headers, body_hash, *self.KEY, self.DATE, "us-east-1")[-64:]

    def test_get(self):
        self.assertEqual(self.signature("GET", "/test.txt", {"range": "bytes=0-9"}, b""),
                         "f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41")

    def test_put(self):
        headers = {"date": "Fri, 24 May 2013 00:00:00 GMT", "x-amz-storage-class": "REDUCED_REDUNDANCY"}
        self.assertEqual(self.signature("PUT", "/test%24file.text", headers, b"Welcome to Amazon S3."),
                         "98ad721746da40c64f1a55b78f14c238d841ea1380cd77a1b5971af0ece108bd")


if __name__ == "__main__":
    unittest.main()
