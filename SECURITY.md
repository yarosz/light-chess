# Security

Please report vulnerabilities privately through GitHub: **Security → Report a vulnerability** on this
repository. Don't open a public issue for security problems.

Puzzles and Games against the computer never use the network. The Puzzles ship inside the Tool
(ADR 0003), and the Player Rating, the history, Missed and the Games stay in the Tool's own storage.
There are no accounts and no telemetry.

Playing a friend is the one network exception (ADR 0004): its Game Events go through the Relay (`relay/`,
`docs/protocol.md`), over HTTPS, with no names or accounts, and each Game's seat secret stays in the
Tool's `no_backup` storage, out of Android's Auto Backup. It exists only in a build with a Relay URL (`RelayConfig.URL`,
`https://chessfax.com`, the address of ChessFax, the Relay's service; 0.6.x used
`https://chess-relay.yarosz.com`, which stays served). Relay issues are in scope too.

Backups (decision log PV52-PV54): Chess keeps a copy of its saves, seat secrets included, in the Tool's
`files/shared/backup` folder. Chess itself sends it nowhere; LightOS reads it (the Tool Manager provider
the `tool-manager-provider` capability adds refuses every caller but the system) and, only if the user
turns Backups on and switches Chess on in Settings > Backups > Sources, copies it to the cloud storage
the user chose. A seat secret in that storage lets whoever reads it move in a live online Game until the
Relay deletes it (30 days after its last action).

Chess declares one permission, INTERNET, for the Relay (`tool/lighttool.toml`). Light's SDK, which
every Tool is built on, merges some into the package: INTERNET, ACCESS_NETWORK_STATE, CAMERA,
VIBRATE, WAKE_LOCK, FOREGROUND_SERVICE and RECEIVE_BOOT_COMPLETED. `scripts/release-check.sh apk`
fails if a release gains any other. Reports of Chess sending or receiving anything over a network are
especially welcome.
