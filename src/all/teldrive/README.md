# Teldrive

AniZen extension for browsing and streaming videos from a Teldrive server.

## Configuration

Open the extension settings and enter:

- **Teldrive API URL**: API base URL, normally `https://your-host/api`.
- **API key**: the value sent in the `X-Api-Key` request header.
- **Root folder ID** (optional): UUID of a folder to use as the extension root. Leave blank to browse the drive root.

The extension lists folders and video files, searches file names, traverses folders recursively for episodes, and opens the Teldrive content endpoint directly. Playback requests include the API key header. HTTP Range requests are passed through to the player and Teldrive server.

The API URL and API key must be configured before browsing. Encrypted-file playback has not been independently verified against a live Teldrive server.

<!-- CI rebuild trigger: signing secrets configured. -->
