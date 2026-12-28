# My Media Windows 11 Companion and Device Sync

Status: Windows desktop gallery foundation added. Device pairing, network transport, synchronization, and Bluetooth integration are not implemented yet.

## Desktop application

- Separate Windows 11 WPF application: `windows/MyMedia.Windows`.
- Targets .NET 8 / Windows 10.0.19041+ APIs; intended for Windows 11.
- Uses user-selected folder roots. It does not copy media when adding a folder.
- Local gallery supports photos, GIF files, and common video formats; file-name and folder-name filtering; type filters; favorites; rescan; open in default Windows handler; show in Explorer; and copy path.
- Settings are stored in the current Windows user's Local AppData under `Ragnarok/MyMedia`.
- Developer branding remains Ragnarok.
- Initial desktop implementation is intentionally independent of the Android app's internal database. The two apps will share a device-sync protocol, not a database file.

## Pairing and network design

Wi-Fi/LAN is the primary connection for browsing, transfer, and sync. The devices must be on the same reachable private network.

Required behavior:
1. Connection is opt-in and has a master enable/disable switch on both devices.
2. Each app displays a device name and a short-lived pairing code. Pairing requires explicit approval on both sides.
3. The user sees the requesting device identity before approval. Paired devices are listed by name, last connection, and trust status; trust can be revoked at any time.
4. Device discovery is limited to the local link. The app must not use a cloud relay, account, public rendezvous service, or remote upload.
5. The listener binds only to the selected private LAN interface. Reject loopback/public/WAN destinations and do not accept arbitrary remote addresses.
6. Use TLS with a per-install certificate and pin the peer certificate after first pairing. The short code authorizes pairing; it is not used as the transport encryption key.
7. Pairing secrets and peer certificate fingerprints are stored in app-private settings. Never log secrets or media contents.
8. The Android app will need Android's `INTERNET` permission to use local TCP sockets. That permission is broad at the OS level, so code must constrain connection targets to paired private-LAN peers and the listener to a private interface. This is a deliberate exception to the current no-network-permission build. No internet endpoint, analytics, cloud API, or remote model call is to be added. CI must verify the final manifest and the network layer's local-address restrictions rather than pretending the permission does not exist.
9. Windows firewall access is requested only for Private networks, never Public networks. The user can keep the connection service disabled.

## Sync behavior

- User chooses one or more folders and media types for each direction.
- Default mode is copy-only. Never delete the source during a sync.
- Compare relative path, file size, modified timestamp, and SHA-256 when needed to detect changes and duplicates.
- Transfer to a temporary destination file, verify length and SHA-256, then atomically rename into place.
- Handle same-name/different-content collisions without overwriting silently. Offer keep both, skip, or explicit replace.
- Keep an on-device sync history with source, destination, timestamp, byte count, and result. No content thumbnails or private metadata leave the selected device except what is required to show the user a transfer list.
- Support one-way send, one-way receive, and explicitly enabled two-way sync.
- Deletion propagation is off by default. If ever added, it requires a separate opt-in and a recoverable confirmation workflow.
- Sync is incremental and resumable; interrupted transfers do not leave partial files presented as complete.

## Bluetooth

Bluetooth is a secondary, user-initiated file-transfer path, not the sync transport:
- Android can hand selected files to Android's Sharesheet, where a Bluetooth target may be available.
- Windows can use its built-in Bluetooth file-transfer workflow when a compatible paired device/profile is available.
- A custom always-on Bluetooth sync protocol is not assumed. Bluetooth profile support varies by PC adapter, driver, and Android device.
- Wi-Fi remains the supported route for background, batch, and two-way sync.

## Implementation order

1. Finish and CI-build the Windows gallery and settings.
2. Add Android and Windows device identity, LAN enable/disable controls, and pairing UI.
3. Implement authenticated TLS pairing and certificate pinning.
4. Implement device discovery and explicit peer approval.
5. Implement one-file transfer with hash verification and safe destination handling.
6. Implement batch transfer, resumable transfers, and history.
7. Implement configurable one-way and two-way incremental sync.
8. Add Bluetooth handoff using platform-supported file-transfer paths.
9. Test on the user's actual Windows 11 PC and Android phone, including wrong PIN, untrusted peer, revoked peer, Wi-Fi disconnect, duplicate names, partial transfers, and disabled networking.

No UI control may imply that pairing, transfer, or sync works until its corresponding implementation and tests are complete.
