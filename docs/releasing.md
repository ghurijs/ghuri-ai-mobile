# Releasing

One release gives one version to three things:

- `org.ghuri:ai-chat` (module `chat/`, Kotlin Multiplatform: `ai-chat`, `ai-chat-android`, `ai-chat-jvm`,
  `ai-chat-iosarm64`, `ai-chat-iossimulatorarm64`), at `https://maven.ghuri.org`;
- `org.ghuri:ai-chat-compose` (module `chat-compose/`, Android AAR), at `https://maven.ghuri.org`;
- the Swift package `GhuriAIChatUI` (`Package.swift` at the repo root), by a git tag.

`demo/` and `ios/shared/` are never published.

The version is `VERSION_NAME` in `gradle.properties`, and only there. The tag is `v` + that version (`v0.1.0`).

`https://maven.ghuri.org` is our own address: a public, read-only Cloudflare R2 bucket, `ghuri-maven`. Versions up to 0.4.0
are also on Maven Central and stay there; nothing new is published there.

**Who does what.** Build changes are made in pull requests and reviewed. The owner decides every merge and every
release, and holds every secret. Nothing in this repository can publish by itself: the release workflow builds and
signs, then waits in GitHub until the owner approves the upload. Only then does it get the bucket's key.

## How it is built

- `com.vanniktech.maven.publish` **0.35.0** (in `gradle/libs.versions.toml`), configured in the root
  `build.gradle.kts`; coordinates and POM fields come from `gradle.properties` (shared) and each module's own
  `gradle.properties` (artifact id, name, description). 0.35.0 is the newest version that works with this build
  (Gradle 8.14, AGP 8.9, Kotlin 2.1); 0.36.0 and later need Gradle 9, AGP 8.13 and Kotlin 2.2.
- Gradle writes only to `build/local-repo/`; it has no task that publishes anywhere. `scripts/publish-to-maven.py` uploads
  that folder to the bucket, from the release workflow.
- Each publication has a POM (name, description, url, Apache-2.0 licence, developer, scm), a `.module` file, a
  sources jar, an empty javadoc jar (a placeholder; the API docs are the KDoc in the sources jar and the README) and
  `.md5`/`.sha1` checksums.
- **Signing** is on only when `signingInMemoryKey` is given. Without it, local and CI dry runs work unsigned; the upload
  refuses a file without a signature.

What the upload keeps to:

- **A published version never changes.** The script first compares every file of that version already in the bucket. If
  one is different, it stops before writing anything. Identical files are skipped, so a stopped upload can be finished.
- The lists of versions (`maven-metadata.xml`) are written last, and a version is only ever added to them.
- `.sha256`, `.sha512` and the checksums of `.asc` files are left out. Gradle and Maven work with `.md5` and `.sha1`, and
  the `.module` file has the SHA-256 and SHA-512 of the files it names.
- **Do not open a new version's address before it is uploaded.** Cloudflare keeps a "not found" for a `.jar` for about three
  minutes, and builds fail in that time. The script looks in the bucket itself, and downloads from the public address
  only after the upload, to compare every file.

| Secret | Where in GitHub | What it is |
|---|---|---|
| `SIGNING_KEY` | repository secret | the Ghuri release key, private half, ASCII-armoured (Gradle's `signingInMemoryKey`) |
| `SIGNING_PASSWORD` | repository secret | that key's passphrase (Gradle's `signingInMemoryKeyPassword`) |
| `R2_MAVEN_ACCESS_KEY_ID` | secret of the environment `maven` | the bucket key's id |
| `R2_MAVEN_SECRET_ACCESS_KEY` | secret of the environment `maven` | the bucket key itself: it can write to `ghuri-maven` and nothing else |

A Gradle property can also be given as the environment variable `ORG_GRADLE_PROJECT_<name>`, which is how the workflow
passes the signing key. Never put any of them in `gradle.properties`, in `~/.gradle/gradle.properties` of a shared
machine, in a file in the repository, or on a command line.

## Once (the owner)

The signing key and its two secrets exist since 0.1.0 (see "The signing key" below). These steps set up the new address.
Do them in this order.

### 1. The approval step in GitHub

Do this before the key exists, so the key is never in a place without an approval.

1. Open https://github.com/ghurijs/ghuri-ai-mobile/settings/environments and click **New environment**. Name it `maven`,
   then click **Configure environment**.
2. Select **Required reviewers** and enter yourself. Leave **Prevent self-review** off: you push the tag and approve it
   too, so with it on nobody could approve.
3. Deselect **Allow administrators to bypass configured protection rules**. Click **Save protection rules**.
4. Under **Deployment branches and tags**, choose **Selected branches and tags**, then **Add deployment branch or tag
   rule**. Set "Ref type" to **Tag**, enter `v*`, and click **Add rule**. Add no branch rule.
5. Check it:

   ```bash
   gh api repos/ghurijs/ghuri-ai-mobile/environments/maven
   ```

   `protection_rules` must have `required_reviewers` with your name, and `can_admins_bypass` must be `false`. Then:

   ```bash
   gh api repos/ghurijs/ghuri-ai-mobile/environments/maven/deployment-branch-policies
   ```

   It must show one rule: `v*`, of type `tag`.

If a release runs before the environment exists, GitHub makes one without any rule. It has no key, so the upload stops,
but do steps 1 to 4 on it before storing the key.

### 2. The bucket's key in Cloudflare

1. In the Cloudflare dashboard open **R2 object storage** (https://dash.cloudflare.com/?to=/:account/r2/overview). Under
   **Account Details**, select **Manage** next to **API Tokens**.
2. Select **Create Account API token**. It belongs to the account, not to one person's login.
3. Name it `ghuri-ai-mobile releases`. Under **Permissions** choose **Object Read & Write**. Limit it to specific
   buckets and pick only `ghuri-maven`. Leave the expiry open, or choose a date and note it.
4. Select **Create Account API token**. Keep the page open: it shows the **Access Key ID** and the **Secret Access Key**
   only this once.

### 3. Store the key in the environment

Each command asks for its value. Paste it there; never put it on the command line.

```bash
gh secret set R2_MAVEN_ACCESS_KEY_ID --env maven -R ghurijs/ghuri-ai-mobile
```

```bash
gh secret set R2_MAVEN_SECRET_ACCESS_KEY --env maven -R ghurijs/ghuri-ai-mobile
```

Check that both names are there, then close the Cloudflare page:

```bash
gh secret list --env maven -R ghurijs/ghuri-ai-mobile
```

Never store these two as repository secrets: any workflow could then read them without an approval.

### 4. Delete the two Maven Central secrets

Do this after the pull request that moved releases here is merged. Nothing uses them any more.

```bash
gh secret delete MAVEN_CENTRAL_USERNAME -R ghurijs/ghuri-ai-mobile
```

```bash
gh secret delete MAVEN_CENTRAL_PASSWORD -R ghurijs/ghuri-ai-mobile
```

Old tags still contain the old workflow. Without these secrets it stops at its first check.

### The signing key

Already done; this is how, in case the key must be made again. It is used only for Ghuri releases, never for another
product.

1. Make it on the owner's Mac. Choose "RSA (sign only)", 4096 bits, an expiry (for example 3y), the name "Ghuri" and a
   Ghuri address, and a strong passphrase:

   ```bash
   gpg --full-generate-key
   ```

   Note its id (`KEYID` below):

   ```bash
   gpg --list-secret-keys --keyid-format long
   ```

2. Publish the public half, so anyone can check a signature:

   ```bash
   gpg --keyserver keyserver.ubuntu.com --send-keys KEYID
   ```

   ```bash
   gpg --keyserver keys.openpgp.org --send-keys KEYID
   ```

   keys.openpgp.org shows the name and address only after it emails a link to confirm them.
3. Store the armoured private key and its passphrase in DevVault, and keep an offline backup. A lost key means a new key,
   and a stolen one must be revoked on the key servers.
4. Store both as GitHub secrets. The first command never shows the key; the second asks for the passphrase:

   ```bash
   gpg --armor --export-secret-keys KEYID | gh secret set SIGNING_KEY -R ghurijs/ghuri-ai-mobile
   ```

   ```bash
   gh secret set SIGNING_PASSWORD -R ghurijs/ghuri-ai-mobile
   ```

**The form of `SIGNING_KEY`:** the whole output of `gpg --armor --export-secret-keys KEYID`, exactly as gpg prints
it: from `-----BEGIN PGP PRIVATE KEY BLOCK-----` to `-----END PGP PRIVATE KEY BLOCK-----`, line breaks kept. The
command above stores exactly that. This was tested: a signed publish to `build/local-repo` with a throwaway key
given this way signed all 33 files, and `gpg --verify` passed on each kind (POM, `.module`, jar, AAR, klib,
sources and javadoc jars). The plugin's code comments describe an older single-line form (first line and last two
lines removed, line breaks taken out). It also worked in the same test, but use the full block: it is what gpg
prints and what the command above stores. Do not join the full block into one line while keeping its first and
last lines. The same form goes in DevVault and in `ORG_GRADLE_PROJECT_signingInMemoryKey` on a Mac
(`"$(gpg --armor --export-secret-keys KEYID)"`, in quotes, keeps the line breaks).

## Each release

### 1. Prepare (a pull request; reviewed; merged by the owner)

- Set `VERSION_NAME` in `gradle.properties` (no `-SNAPSHOT`).
- Update the version in `README.md`'s install snippets.
- CI must be green on `main`, including the job "iOS simulator tests", which runs the dry run below.

### 2. Dry run (anyone, any time; no key, nothing uploaded)

```bash
./gradlew publishAllPublicationsToLocalRepoRepository
```

```bash
scripts/check-local-repo.sh
```

This writes every publication, unsigned, to `build/local-repo/` (git-ignored) and checks that every artifact, sources
jar, javadoc jar, checksum and POM field is there and that `ai-chat-compose` depends on `org.ghuri:ai-chat` by its
coordinates. It must run on a Mac: the iOS klibs are built only there. To try the result in another project, add
`maven { url = uri("file:///…/ghuri-ai-mobile/build/local-repo") }` to its repositories. (`./gradlew publishToMavenLocal`
also works, into `~/.m2`.)

With the signing key given (the two `ORG_GRADLE_PROJECT_signing…` variables, and `--no-configuration-cache`), the same
task signs every file, and `scripts/check-local-repo.sh --signed` also requires a `.asc` beside each one. The release
workflow uploads exactly the files this makes.

### 3. Push the tag (the owner)

From the merged commit on `main`:

```bash
git tag -a v0.5.0 -m "0.5.0"
```

```bash
git push origin v0.5.0
```

The tag also releases the Swift package at once (below), before the approval, so push it only for a commit you mean to
release.

The workflow "Release to maven.ghuri.org" (`.github/workflows/release.yml`) starts. Its first job, on a Mac, checks that the
commit is on `main`, that the tag is `v` + `VERSION_NAME` and that the signing secrets are set. Then it builds and signs
everything, runs the file check above and keeps the files with the run.

### 4. Approve (the owner)

1. Open the run in https://github.com/ghurijs/ghuri-ai-mobile/actions/workflows/release.yml. The job "Build and sign" must be
   green. Its log lists the files of the six libraries, and the run's artifact `maven-release` has them.
2. Click **Review deployments**, select `maven`, and click **Approve and deploy**. **This cannot be undone**: a published
   version is never changed, only followed by a new one. To stop instead, click **Reject**; nothing is uploaded.
3. The second job uploads the files, then the lists of versions. Then it downloads everything from
   `https://maven.ghuri.org` and compares it, trying again for up to five minutes. Green means the version is out.

A run waits for an approval for up to 30 days.

### 5. If it stops

- **Before the upload** (the build failed, or a guard said no): read the error. If the code must change, release the next
  version. Otherwise run it again as below.
- **During the upload, or after a Reject**: open the same run and choose **Re-run jobs › Re-run failed jobs**, then
  approve again. It uses the same files and uploads only what is missing. Do not choose "Re-run all jobs": that
  builds and signs again, and the new files differ from the ones already uploaded.
- **"Everything is uploaded, but …"**: the version is out, but the public address did not serve every file in time. Wait a
  few minutes and re-run the failed job. It uploads nothing again; it only checks.
- **The run is older than 30 days, or is gone**: start the workflow again for the tag. It builds and signs again, so this
  works only if nothing of that version was uploaded:

  ```bash
  gh workflow run release.yml --ref v0.5.0
  ```

- **"… is already in the bucket with other content"**: nothing was written by this run. Do not delete or replace files in the
  bucket; release the next version.

### 6. After

- Optionally make a GitHub release for the tag with a short changelog.
- Set `VERSION_NAME` to the next version in a new pull request when work on it starts.

## The Swift package

`GhuriAIChatUI` is released by the same git tag; Swift Package Manager reads versions from tags. The tag must be a
semantic version: `v0.1.0` (SwiftPM accepts the leading `v`, so one tag serves Maven and Swift). `Package.swift` needs no
change: it has no version field, and it is pure Swift with no binary target, so nothing is uploaded anywhere.

An app adds the package by this repository's URL with "Up to Next Minor Version" from `0.1.0` (while the version is
0.x, a new minor version may change the API). It must use the **same version** of the Swift package, of
`org.ghuri:ai-chat` in its KMP shared module, and of `ios/Adapter/GhuriChatAdapter.swift` (copy it from that tag): the
adapter binds the two.
