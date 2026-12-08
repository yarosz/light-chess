# A Relay that knows no chess

Moved to ChessFax with the Relay: https://github.com/chessfax/relay/blob/main/docs/adr/0002-a-relay-that-knows-no-chess.md

Amended by PV67 (protocol v3.1, 2026-12-08; decision log): the Relay now judges every entry before
it stores it, through a rules module it does not contain (chessfax/protocol's `rules/chess.js`, PV71, held to the
same conformance vectors as this Tool's rules core, and to its random Games). The Tool still checks every Game Event and
compares digests itself; a refusal (`422 illegal_move`, `wrong_result`, `wrong_hash`) means the two
rules implementations disagree, and the Tool rolls the entry back at once.
