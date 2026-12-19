# Release signing

Every public Maple build must be signed with the same permanent key. Android refuses
to update an installed app whose certificate changed, so the CI build fails instead of
falling back to the debug key.

## Permanent certificate

The release keystore is created once and kept safe. Fill this section with its details
after the first keystore is generated:

- Alias: `maple`
- SHA-256: _(isi setelah keystore dibuat)_
- Validity: _(isi setelah keystore dibuat)_

The keystore itself is **not** committed. It is stored in the GitHub Actions secrets of
`HiuraKiyowoo/maple-build`:

| Secret | Purpose |
| --- | --- |
| `KEYSTORE_BASE64` | Base64 of the `.jks` file |
| `KEYSTORE_PASSWORD` | Store and key password |
| `KEY_ALIAS` | `maple` |

## Local release build

```bash
export KEYSTORE_PATH=/secure/path/maple-release.jks
export KEYSTORE_PASSWORD='…'
export KEY_ALIAS=maple
gradle assembleRelease -PabiSplits=false
```

Without those variables the release task fails with a clear message; debug builds are
unaffected.

## First install

The first public Maple release is the first install for everyone, so no migration from an
older package is needed. From then on all releases keep the same certificate and update in
place.
