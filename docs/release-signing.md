# Android release signing

The release workflow is manual and requires a stable signing key. Do not commit the keystore or passwords to the repository, and do not paste them into a chat.

## 1. Create the keystore

Run this locally on a trusted machine with JDK 17:

```powershell
keytool -genkeypair -v -keystore mymedia-release.jks -alias mymedia -keyalg RSA -keysize 4096 -validity 10000
```

Choose a strong keystore password and key password. Keep the keystore and passwords backed up in a secure password manager or encrypted backup. Losing the signing key prevents installing future updates over builds signed with that key.

## 2. Add GitHub Actions secrets

In the repository, open **Settings → Secrets and variables → Actions → New repository secret** and add:

- `ANDROID_KEYSTORE_BASE64`: the base64 encoding of the complete `mymedia-release.jks` file.
- `ANDROID_KEYSTORE_PASSWORD`: the keystore password.
- `ANDROID_KEY_ALIAS`: `mymedia` (or the alias you selected).
- `ANDROID_KEY_PASSWORD`: the key password.

Create the base64 value without line wrapping.

PowerShell:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("mymedia-release.jks"))
```

macOS/Linux:

```sh
base64 < mymedia-release.jks | tr -d '\n'
```

Do not put the base64 output, keystore, or passwords in source control.

## 3. Build the signed release

After the secrets are configured:

1. Open **Actions → Android signed release**.
2. Choose **Run workflow** on the intended development branch.
3. Wait for the workflow to download the bundled model, assemble the release APKs, verify their signatures, and check that neither network permission is present.
4. Download the `my-media-android-signed-release` artifact.

The workflow produces ABI-split APKs for `arm64-v8a` and `x86_64`. Most Android phones use the ARM64 APK. Keep the same keystore for every subsequent release.

The signed release is not considered ready until ARM64 installation, first-run model setup, indexing, visual search, and file operations have been tested on a physical device. The debug APK from the regular Android build is not a substitute for this signed release.
