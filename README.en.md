# AniZen Teldrive Extension

An AniZen extension for browsing folders and video files from a Teldrive server and playing them as episodes.

This repository maintains **one extension only: Teldrive**. The `repo` branch is used to publish the extension catalog and APK.

## Add the repository to AniZen

Enter this URL in AniZen's extension repository settings:

```text
https://raw.githubusercontent.com/rule34kr/anizen-extensions/repo/index.min.json
```

The catalog may be empty during the initial setup. Teldrive will appear after a successful build and publication.

## Extension settings

After installing the extension, configure:

| Setting | Description |
|---|---|
| Teldrive API URL | API base URL of your Teldrive server, usually `https://host/api` |
| API key | The value for the Teldrive `X-Api-Key` header |
| Root folder ID | Optional folder UUID to use as the browsing root |

Include `/api` in the API URL. The extension appends the `/v1/files` and content endpoint paths.

## Features

- Browse the drive root or a configured folder
- List folders and video files
- Search by filename
- Collect videos recursively as episodes
- Play directly through the Teldrive content endpoint
- Send the `X-Api-Key` header with playback requests
- Leave HTTP Range handling to the player and Teldrive server

## Build and publication

The extension module uses the Keiyoushi Extensions Gradle plugin and Extensions-lib v16. GitHub Actions is designed to use the SalmanBappi extension build environment to build only this Teldrive module, then publish the APK and catalog to the `repo` branch.

Before running the release workflow, add these repository secrets under **Settings → Secrets and variables → Actions**:

- `SIGNING_KEY`: Base64-encoded JKS keystore
- `ALIAS`: signing key alias
- `KEY_STORE_PASSWORD`: keystore password
- `KEY_PASSWORD`: key password

Keep the same signing key for every release so AniZen can update an existing installation. Replacing the key may prevent in-app updates.

## Development status

This is an initial implementation. Do not consider it stable until it has been tested against a live Teldrive server for API access, folder browsing, search, HTTP Range streaming, and installation/update behavior in AniZen. Playback of encrypted files has not been verified.

## Attribution and licensing

The build layout references [SalmanBappi/sb-extensions-source](https://github.com/salmanbappi/sb-extensions-source). The extension API and shared build tooling come from the Keiyoushi extension ecosystem.

The license and copyright notices for this repository and any derived upstream code will be documented after the applicable upstream terms have been reviewed.
