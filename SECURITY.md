# Security policy

## Supported versions

Only the latest release gets fixes.

## Reporting a vulnerability

Please do not open a public issue for a security problem. Report it privately through
[GitHub's vulnerability reporting](https://github.com/AbdulRafay517/commentary_mic/security/advisories/new).
You should hear back within a week.

## Verifying a release

Release APKs are built by the [release workflow](.github/workflows/release.yml) and signed with one key.
Check the certificate before installing a copy you got from anywhere else:

```sh
apksigner verify --print-certs commentary-mic-<version>.apk
```

The SHA-256 certificate digest must be:

```
be987ee3cdadedb351da50d0e786ae283c330ada133845a0bb9886a636af6924
```
