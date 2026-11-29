# Releasing

One release gives one version to three things:

- `org.ghuri:ai-chat` (module `chat/`, Kotlin Multiplatform: `ai-chat`, `ai-chat-android`, `ai-chat-jvm`,
  `ai-chat-iosarm64`, `ai-chat-iossimulatorarm64`), on Maven Central;
- `org.ghuri:ai-chat-compose` (module `chat-compose/`, Android AAR), on Maven Central;
- the Swift package `GhuriAIChatUI` (`Package.swift` at the repo root), by a git tag.

`demo/` and `ios/shared/` are never published.

The version is `VERSION_NAME` in `gradle.properties`, and only there. The tag is `v` + that version (`v0.1.0`).

**Who does what.** Build changes are made in pull requests and reviewed. The maintainer (the owner of the Central Portal
account) decides every merge and every publish, holds every secret, and is the only one who presses "Publish" in the
portal. Nothing in this repository can publish by itself: the release workflow uploads a deployment that waits for that
click.

## How it is built

- `com.vanniktech.maven.publish` **0.35.0** (in `gradle/libs.versions.toml`), configured in the root
  `build.gradle.kts`; coordinates and POM fields come from `gradle.properties` (shared) and each module's own
  `gradle.properties` (artifact id, name, description). 0.35.0 is the newest version that works with this build
  (Gradle 8.14, AGP 8.9, Kotlin 2.1); 0.36.0 and later need Gradle 9, AGP 8.13 and Kotlin 2.2.
- Uploads go to the **Central Portal** (`central.sonatype.com`) through its Publisher API, as one deployment of type
  `USER_MANAGED`: the portal validates it and then waits for "Publish" (`publishToMavenCentral(automaticRelease = false)`).
  Never use `publishAndReleaseToMavenCentral`.
- Each publication has a POM (name, description, url, Apache-2.0 licence, developer, scm), a `.module` file, a
  sources jar, an empty javadoc jar (Central accepts placeholder javadoc jars; the API docs are the KDoc in the
  sources jar and the README) and `.md5`/`.sha1` checksums.
- **Signing** is on only when `signingInMemoryKey` is given. Without it, local and CI dry runs work unsigned, and any
  `…ToMavenCentralRepository` task fails before anything is uploaded.

| Secret (GitHub Actions) | Gradle property it becomes | What it is |
|---|---|---|
| `MAVEN_CENTRAL_USERNAME` | `mavenCentralUsername` | the Central Portal **user token**'s username (not the login) |
| `MAVEN_CENTRAL_PASSWORD` | `mavenCentralPassword` | the user token's password |
| `SIGNING_KEY` | `signingInMemoryKey` | the Ghuri release key, private half, ASCII-armoured |
| `SIGNING_PASSWORD` | `signingInMemoryKeyPassword` | that key's passphrase |

A Gradle property can also be given as the environment variable `ORG_GRADLE_PROJECT_<name>`, which is how the workflow
passes them. Never put any of them in `gradle.properties`, in `~/.gradle/gradle.properties` of a shared machine, in a
file in the repository, or on a command line that is logged (`-P…`).

## Once, before the first release (the maintainer)

1. **Namespace.** In https://central.sonatype.com/publishing/namespaces, check that `org.ghuri` shows **Verified**. If
   it still shows "Verification Pending" a few hours after the DNS TXT record went live, write to
   central-support@sonatype.com. The TXT record can be removed after it is verified.
2. **User token.** Already made and stored in DevVault as "Maven User Token". It expires on the date chosen when it was
   made; a new one is made at https://central.sonatype.com/usertoken (it is shown only once).
3. **A GPG key for Ghuri releases** (a new one, only for this; never another product's key). On the maintainer's Mac:

   ```bash
   gpg --full-generate-key
   ```

   Choose "RSA (sign only)", 4096 bits, an expiry (for example 3y), the name "Ghuri" and a Ghuri address, and a strong
   passphrase. "Sign only" gives a single primary key, which is what Central verifies with (Central cannot verify a
   signing subkey). Then note the key id:

   ```bash
   gpg --list-secret-keys --keyid-format long
   ```

4. **Publish the public half** to the key servers Central reads (`KEYID` is the id from step 3):

   ```bash
   gpg --keyserver keyserver.ubuntu.com --send-keys KEYID
   ```

   ```bash
   gpg --keyserver keys.openpgp.org --send-keys KEYID
   ```

   keys.openpgp.org shows the name and address only after it emails a link to confirm them; keyserver.ubuntu.com is
   enough for Central. Check with `gpg --keyserver keyserver.ubuntu.com --recv-keys KEYID`.
5. **Store the four values in DevVault**: a new item (for example "Ghuri release GPG key") with the armoured private key
   (`gpg --armor --export-secret-keys KEYID`) and its passphrase, beside "Maven User Token". Keep an offline backup
   of the key as well: a lost key means a new key, and a stolen one must be revoked on the key servers.
6. **Store them as GitHub secrets** of `ghurijs/ghuri-ai-mobile` (Settings › Secrets and variables › Actions), or with
   `gh`, which reads the value from standard input so it never lands in a file or the shell history:

   ```bash
   gpg --armor --export-secret-keys KEYID | gh secret set SIGNING_KEY -R ghurijs/ghuri-ai-mobile
   ```

   ```bash
   gh secret set SIGNING_PASSWORD -R ghurijs/ghuri-ai-mobile
   ```

   ```bash
   gh secret set MAVEN_CENTRAL_USERNAME -R ghurijs/ghuri-ai-mobile
   ```

   ```bash
   gh secret set MAVEN_CENTRAL_PASSWORD -R ghurijs/ghuri-ai-mobile
   ```

   (The last three ask for the value.)

   **The form of `SIGNING_KEY`:** the whole output of `gpg --armor --export-secret-keys KEYID`, exactly as gpg prints
   it: from `-----BEGIN PGP PRIVATE KEY BLOCK-----` to `-----END PGP PRIVATE KEY BLOCK-----`, line breaks kept. The
   command above stores exactly that. This was tested: a signed publish to `build/local-repo` with a throwaway key
   given this way signed all 33 files, and `gpg --verify` passed on each kind (POM, `.module`, jar, AAR, klib,
   sources and javadoc jars). The plugin's code comments describe an older single-line form (first line and last two
   lines removed, line breaks taken out). It also worked in the same test, but use the full block: it is what gpg
   prints and what the command above stores. Do not join the full block into one line while keeping its first and
   last lines. The same form goes in DevVault and in `ORG_GRADLE_PROJECT_signingInMemoryKey` on a Mac
   (`"$(gpg --armor --export-secret-keys KEYID)"`, in quotes, keeps the line breaks).

   Optionally, put the four secrets in a GitHub **environment** with required
   reviewers and add `environment:` to `.github/workflows/release.yml`, so even a pushed tag waits for an approval.

## Each release

### 1. Prepare (a pull request; reviewed; merged by the maintainer)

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
workflow runs this signed dry run before it uploads.

### 3. Upload (the maintainer)

**From GitHub Actions** (preferred): push the tag from the merged commit on `main`, or run the workflow by hand.

```bash
git tag -a v0.1.0 -m "0.1.0" && git push origin v0.1.0
```

The workflow "Release to Maven Central" (`.github/workflows/release.yml`, macOS) checks that the commit is on `main`, that
all four secrets are set, and that the tag is `v` + `VERSION_NAME`. Then it runs the signed dry run and its check, and
then `./gradlew publishToMavenCentral` with the four secrets. Run by hand (Actions › Release to Maven Central › Run
workflow, on `main`), it does the same without the tag check. The tag also releases the Swift package (below), so push
it only for a commit you mean to release.

**From a Mac** (if Actions cannot be used): in a clean checkout of the tagged commit, give the four values only to this
one command, as environment variables, for example through DevVault (`run_with_secrets`, which the maintainer
approves) or exported in a terminal that is closed afterwards:

```bash
ORG_GRADLE_PROJECT_mavenCentralUsername=… ORG_GRADLE_PROJECT_mavenCentralPassword=… \
ORG_GRADLE_PROJECT_signingInMemoryKey="$(gpg --armor --export-secret-keys KEYID)" \
ORG_GRADLE_PROJECT_signingInMemoryKeyPassword=… \
./gradlew publishToMavenCentral --no-configuration-cache
```

(`--no-configuration-cache`: the configuration cache would keep the values on disk.) Either way the build ends right
after the upload (with manual publishing the plugin does not wait for the portal's validation); it does not publish.

### 4. Check and publish in the portal (the maintainer)

1. Open https://central.sonatype.com/publishing/deployments. The deployment is named `org.ghuri-0.1.0`.
2. Its state goes PENDING → VALIDATING → **VALIDATED**. If it is FAILED, read the errors (a missing signature, a POM
   field, a namespace not verified), press **Drop**, fix, and upload again; nothing was published.
3. In VALIDATED, open it and check the file list: the six artifact ids above, each with `.pom`, `.module`, the main
   file (`.jar`, `.aar` or `.klib`), `-sources.jar`, `-javadoc.jar`, and a `.asc` signature and checksums for each file.
4. Press **Publish**. This cannot be undone: a version on Maven Central can never be changed or removed, only followed
   by a new version. It shows as PUBLISHING, then PUBLISHED; the files reach https://repo1.maven.org/maven2/org/ghuri/
   within about half an hour, and search a while later.

### 5. After

- If the release was not made from a tag, tag the published commit now (`v0.1.0`), so the Swift package has it too.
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
