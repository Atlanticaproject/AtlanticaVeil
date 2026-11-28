# Notices

AtlanticaVeil is Copyright (c) 2026 Atlantica and is licensed under the MIT License
(see `LICENSE`).

## Clean-room statement

The 1.2.0 rewrite is a clean-room implementation written for this project.

- No source code was copied from PlayerCulling or RaycastedAntiESP. Those projects
  are licensed under AGPLv3; they were consulted only as a description of known
  ESP/freecam attacks, not as an implementation source.
- RayTraceAntiXray is MIT-licensed and is credited as prior art for the idea of
  server-side terrain masking.
- Paper, Folia, Leaf and PacketEvents are used through their public APIs under their
  own licenses.

Because no AGPLv3 code is included, AtlanticaVeil remains MIT-licensed.

## Third-party runtime dependencies

| Project | License | Use |
|---|---|---|
| Paper API | GPLv3 (API) | Server API, compile-only |
| PacketEvents | GPLv3 | Packet inspection and rewriting at runtime |
| Folia / Leaf | GPLv3 | Supported server platforms |

These are separate programs loaded by the server; they are not bundled into the
AtlanticaVeil jar.

Source: <https://github.com/Atlanticaproject/AtlanticaVeil>
