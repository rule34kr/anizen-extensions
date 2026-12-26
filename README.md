# Ani Extensions

A community-maintained collection of extensions for compatible anime and manga reader apps, including **Komikku, Anikku, AniZen, Aniyomi**, and other compatible forks.

This repository brings extensions for multiple services and sources together in one place. It is **not dedicated to a single extension or app**.

[한국어 README](README.ko.md)

## Install

1. Install a compatible reader app.
2. Open the app's extension repository settings.
3. Add this repository URL:

   ```text
   https://raw.githubusercontent.com/rule34kr/anizen-extensions/repo/index.min.json
   ```

4. Refresh the extension list, then install the extension you want.

The exact menu names may differ between apps. The app must support the extension format and API used by the relevant extension.

## Supported apps

The repository is intended for compatible versions of:

- [Komikku](https://github.com/komikku-app/komikku)
- [Anikku](https://github.com/aniyomiorg/aniyomi)
- [AniZen](https://github.com/salmanbappi/AniZen)
- [Aniyomi](https://github.com/aniyomiorg/aniyomi)

Compatibility is not guaranteed across every app version or fork. An extension may work in one app and require changes in another.

## Available extensions

| Extension | Description |
| --- | --- |
| **Teldrive** | Browse folders and stream video files from a Teldrive server. Supports multiple server profiles, folder layouts, NFO metadata, JPG/JPEG/PNG/WebP folder covers, and external subtitle files. |

More extensions may be added over time. The list above reflects the extensions currently maintained in this repository.

## Teldrive

Teldrive is configured independently for each extension instance.

- **API URL:** Teldrive API base URL, including the `/api` path.
- **API key:** The key sent in the `X-Api-Key` request header.
- **Root folder name:** Optional folder name at the drive root from which browsing should start.
- **Folder structure:** Choose between the Jellyfin-style layout and the Explorer-style streamer-to-title layout.

Folder covers are looked up when the folder list is loaded, so supported images can appear without first opening each folder. Supported cover formats are JPG, JPEG, PNG, and WebP, using the conventional names `poster`, `folder`, `cover`, or `default` with the corresponding extension.

The extension can read NFO metadata, list video files as episodes, and load supported subtitle files stored alongside videos. Actual image decoding, playback, and subtitle behavior also depend on the reader app, server responses, and player implementation.

## Repository layout

- `src/` — extension source modules.
- `repo` branch — generated extension APKs and repository index used by compatible reader apps.
- `.github/workflows/` — build and publication workflows.

The current automated build workflow is configured for the Teldrive module. Adding a source module does not by itself mean that it is already included in the published catalog.

## Development

Contributions and issue reports are welcome.

When reporting a problem, include:

- The reader app and version.
- The extension name and version.
- The steps needed to reproduce the issue.
- Relevant logs or screenshots, with API keys and other credentials removed.

For changes to an extension, keep app compatibility in mind and document any service-specific setup requirements.

## Disclaimer

This is an independent community project. It is not affiliated with, endorsed by, or an official distribution channel of Komikku, Anikku, AniZen, Aniyomi, or the services accessed by its extensions.

Extensions may access third-party services. You are responsible for complying with the terms and policies that apply to those services.
