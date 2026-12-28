# AğPaylaş (LanShare) Protocol v1

## Overview
A zero-configuration, PIN-free peer-to-peer local network (LAN) folder sharing protocol. Every device runs both an HTTP server and a UDP discovery beacon, allowing Windows, Android, Android TV, and web browsers to automatically recognize, pair with, browse, download from, upload to, and edit files on each other.

## 1. UDP Discovery & Auto-Pairing (Port `45454`)
- Transport: UDP broadcast (`255.255.255.255:45454` + interface broadcast addresses).
- Interval: Every 2 seconds.
- Expiry: Devices not seen for 12 seconds are marked `offline` (kept in known/paired devices list).
- Payload (UTF-8 JSON):
```json
{
  "app": "agpaylas",
  "proto": 1,
  "id": "uuid-v4",
  "name": "Ev-PC",
  "platform": "windows",
  "httpPort": 45455,
  "shareLabel": "Paylasim",
  "accessMode": "full",
  "version": "1.0.0"
}
```
- Platforms: `"windows"`, `"android"`, `"android_tv"`, `"other"`.
- Access modes: `"full"`, `"read_upload"`, `"read_only"`.

## 2. HTTP REST API (Default Port `45455`)
All responses use UTF-8 JSON unless streaming binary data. Errors return `{"error": "<message>", "code": "<CODE>"}`.

| Endpoint | Method | Description |
| --- | --- | --- |
| `/api/info` | `GET` | Device metadata (`id`, `name`, `platform`, `httpPort`, `shareLabel`, `accessMode`, `version`, `proto`, `shareReady`). |
| `/api/peers/hello` | `POST` | Mutual auto-pairing handshake. Accepts caller's peer JSON and returns this device's info. |
| `/api/files?path=<rel>` | `GET` | Lists directory entries: `{path, items: [{name, relativePath, isDir, size, modifiedAt, mimeType, editable}]}`. |
| `/api/files/download?path=<rel>` | `GET` | Streams file with `Accept-Ranges: bytes` support (resume + video streaming). |
| `/api/files/preview?path=<rel>` | `GET` | Inline preview for images/audio/video or text content (`{content, modifiedAt, size, mimeType}`). |
| `/api/files/content?path=<rel>` | `PUT` | Saves edited text content (`{content, expectedMtime}`). Returns `409 CONFLICT` if modified on disk since load. |
| `/api/files/upload?path=<dir>&conflict=rename\|overwrite\|skip` | `POST` | Streaming `multipart/form-data` upload (field `file`, supports multiple files). |
| `/api/files/mkdir` | `POST` | Creates folder (`{path, name}`). |
| `/api/files/rename` | `POST` | Renames file/folder (`{path, newName}`). |
| `/api/files/move` | `POST` | Moves or copies file/folder (`{sourcePath, targetDir, copy}`). |
| `/api/files?path=<rel>` | `DELETE` | Deletes file or folder recursively. |
| `/api/download-zip?path=<rel>` | `GET` | Streams folder as a `.zip` archive. |
| `/api/events` | `GET` | Server-Sent Events (`text/event-stream`) emitting `refresh` when shared files change. |

## 3. Local-Only Management API (`/api/local/*`)
Accessible strictly from loopback (`127.0.0.1` / `::1`):
- `GET /api/local/status` — local config, local IPs, share URL, version, known/paired peers.
- `POST /api/local/config` — update `name`, `accessMode`, `language`, `sharePath`.
- `POST /api/local/pick-folder` — open native OS folder picker dialog.
- `POST /api/local/peers/add` — manually connect/pair by IP/Port.
- `POST /api/local/peers/remove` — remove a device from known/paired list.
- `POST /api/local/open-folder` — open shared folder in Windows Explorer.

## 4. Security Rules
- No PIN required on trusted home LAN; auto-pairing uses persistent `deviceId` (UUID v4).
- All relative paths are normalized and verified to remain inside the shared root directory (`403 FORBIDDEN` on traversal or escaping symlinks).
- Atomic file writes via temporary file + rename for text edits.
- Management endpoints reject non-loopback remote addresses (`403`).
