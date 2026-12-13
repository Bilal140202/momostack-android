# Signing

Release builds are signed with a key that is not in this repository and never will be.

| | |
| --- | --- |
| Alias | `momostack` |
| Certificate DN | CN=MomoStack, O=Ansari Bilal, L=Ahmedabad, ST=Gujarat, C=IN |
| Certificate SHA-256 | `f626934a9843828b4106167174672844529a5ee3c7472982ca6038bb6a13103f` |
| Where the key lives | Held by the maintainer outside this repository, supplied to CI through repository secrets |

## Building without the key

`./gradlew assembleDebug` needs nothing but the Android SDK, and `./gradlew assembleRelease`
produces an unsigned APK when no key is configured. That is the path contributors use.

## Which key signed which build

| Build | Tag | Certificate SHA-256 |
| --- | --- | --- |
| 1.1.2 and later | `v1.1.2` onwards | `f626934a9843828b4106167174672844529a5ee3c7472982ca6038bb6a13103f` |
| 1.0.16 | `v1.0.16` | `f626934a9843828b4106167174672844529a5ee3c7472982ca6038bb6a13103f` |

Every build before 1.0.16 was signed with an earlier key whose keystore was committed to a
repository, so that key is public and must be treated as compromised. Nothing here is signed
with it, and Android refuses to update an old install over it, which is why an uninstall is
needed when moving from 1.0.15 or earlier.

## Verify a download

```sh
apksigner verify --print-certs momostack-release.apk
```

The SHA-256 digest must match the fingerprint above. An APK signed with any other key is not ours.
