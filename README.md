# AtlanticaVeil

Server-side underground masking for Paper, Folia and Leaf. AtlanticaVeil rewrites
outgoing chunks, block updates, block entities and entity packets so a client never
receives caves, ores, chests, spawners, signs or players it should not see through
the terrain.

- Paper / Folia / Leaf 26.3
- Java 25
- PacketEvents 2.14.0 (required)
- Version 1.2.1

## What 1.2.1 fixes

1.2.1 fixes a join crash introduced by 1.2.0 masking. The client disconnected with:

```
Internal Exception: io.netty.handler.codec.DecoderException:
Failed to decode packet 'clientbound/minecraft:level_chunk_with_light'
```

The cause was in `ChunkMasker.with`. A modern 26.3 column has heightmaps and no
legacy biome array, but `Column#getBiomeDataInts()` still returns a non-null array.
The rebuild code therefore chose the legacy `Column(..., NBTCompound heightmaps,
int[] biomes)` constructor, which sets `hasBiomeData = true`. On write, PacketEvents
appends a 256-byte biome array that the 1.18+ chunk packet does not have. Every
following field (tile entities, light) is read from the wrong offset and the client
drops the connection.

The fix rebuilds the column with the heightmap-map constructor and never mixes
heightmaps with a legacy biome array. On top of that:

- `SectionFactory` builds every changed section as a complete 4096-state palette
  (`solid`, `empty`, `filled`) and recounts `blockCount`/`fluidCount` instead of
  relying on `Chunk_v1_18.set`, which miscounts on a singleton palette.
- Null sections are materialised as valid air sections, so the writer never hits a
  null section.
- `ChunkPacketValidator` checks the masked column before it is sent: section count,
  palettes, storage, state ids, heightmaps, biome palette, block counts and tile
  entity coordinates.
- If validation still fails, the chunk is replaced by `SafeChunkFactory.solid`, a
  fully valid solid column, and a rebuild is queued. `chunk.fallback: original`
  exists only for diagnostics and requires `debug: true`; `disconnect` is never
  accepted. An invalid packet is never sent.
- `/veil reload` parses `config.yml` off the main thread and applies it on the global
  region thread; concurrent reload requests are rejected instead of racing.
- Entity visibility uses a per-player check budget and a short verdict cache, and
  repeated warnings are throttled per reason instead of growing a set of chunk keys.

## What 1.2.0 fixes

1.1.0 had three classes of defects:

**Oceans turned to stone.** The warmer used `ChunkSnapshot#getHighestBlockYAt` and
treated water as a surface, so the mask line was placed at the water surface and the
seabed plus everything below it became stone. The packet path used a different
classifier (water is not solid), so the two paths disagreed about the same column.
1.2.0 has one classifier (`TerrainSurfaceClassifier`) and one surface builder
(`SurfaceService`). Water, lava, ice, leaves, logs, plants and thin snow are never a
surface. For an ocean the surface is the seabed: water, ice, coral and kelp above it
stay real, only blocks below the seabed are replaced.

**Remaining voids and cracks.** `ChunkMasker.apply` skipped `null` and empty
sections, so sections that the server sent as air stayed air on the client. It also
mutated section objects owned by the input `Column`, and it picked a single filler
for a whole section even when that section crossed `chunks.filler.lower-y`. 1.2.0
materialises missing sections, deep-copies every touched section, fills a
boundary-crossing section block by block, and never mutates the input column.

**Bases and entities visible through walls.** The old cache returned `NONE` for an
unknown chunk and the packet path read `NONE` as "hide nothing" (fail-open). The
packet listener also called `Bukkit.getPlayer()` and `player.getWorld()` from the
netty thread, the ticker fell back to the global Bukkit scheduler, entities were
hidden only after their spawn packet, and reveal ignored line of sight. 1.2.0 adds a
`SessionRegistry` (no Bukkit world access on netty), generation-checked cache
entries, fail-closed block/entity decisions, packet-level entity filtering, and
line-of-sight reveals.

## How the mask line works

```
maskTop = surfaceY - chunks.depth-allowance - 1
hidden(y) = y <= maskTop
```

`depth-allowance: 0` keeps only the surface block. The default is 0; the old value
`4` is migrated to `0` with a warning, because it left a four-block cave layer.

The Nether uses a fixed top (`chunks.nether.fixed-top-y`), not the surface formula.
The End uses the same formula as the Overworld with `END_STONE`. A column with no
terrain (void world, empty column) has no mask line at all.

Oceans, rivers and lakes use the seabed as their surface. Water and everything above
the seabed are sent unchanged.

Every chunk packet is masked before it is sent. If the cached surface for a chunk is
unknown, block and block-entity updates for that chunk are cancelled and a rebuild
is queued; the client never gets a fallback "send it as is" path.

## Configuration

`plugins/AtlanticaVeil/config.yml`:

| Key | Default | Meaning |
|---|---|---|
| `chunks.enabled` | `true` | Master switch for chunk masking. |
| `chunk.fallback` | `solid` | Sent if a masked chunk fails validation: `solid` (safe), `original` (debug only), `disconnect` (rejected). |
| `chunks.depth-allowance` | `0` | Real blocks kept below the surface, `0..64`. |
| `chunks.surface.ignore-fluids` | `true` | Water/lava are never a surface. Safety-critical. |
| `chunks.surface.ignore-decoration` | `true` | Leaves, logs, plants, thin snow are never a surface. Safety-critical. |
| `chunks.surface.heightmap-hint` | `OCEAN_FLOOR` | Hint only; every candidate is validated. |
| `chunks.surface.full-scan-fallback` | `true` | Scan down to `minY` when the hint is wrong. |
| `chunks.water.preserve` | `true` | Keep water/ice/coral/kelp above the seabed. Safety-critical. |
| `chunks.sections.fill-empty` | `true` | Materialise missing/empty sections. Safety-critical. |
| `chunks.sections.boundary-per-block` | `true` | Fill lower-y boundary sections per block. Safety-critical. |
| `chunks.hide-tile-entities` | `true` | Remove tile entities below the mask line. Safety-critical. |
| `chunks.ignored-worlds` | `[]` | Explicit world names that are not masked. |
| `chunks.filler.upper` | `STONE` | Filler at or above `lower-y`. |
| `chunks.filler.lower` | `DEEPSLATE` | Filler below `lower-y`. |
| `chunks.filler.lower-y` | `0` | Boundary between the two fillers. |
| `chunks.filler.nether` | `NETHERRACK` | Nether filler. |
| `chunks.filler.end` | `END_STONE` | End filler. |
| `chunks.nether.enabled` | `false` | Enable fixed-top Nether masking. |
| `chunks.nether.fixed-top-y` | `-1` | Hide at or below this Y; `-1` disables. |
| `chunks.end.enabled` | `true` | Mask End islands. |
| `chunks.cache.size` | `4096` | Bounded surface cache entries. |
| `chunks.cache.ttl-seconds` | `120` | Surface entry lifetime. |
| `chunks.cache.async` | `true` | Build surfaces on worker threads. |
| `chunks.cache.async-threads` | `2` | Surface workers, `1..16`. |
| `chunks.cache.fail-closed` | `true` | Unknown surface never means "show everything". |
| `chunks.cache.dirty-rebuild` | `true` | Invalidate and rebuild after world changes. |
| `chunks.cache.generation-check` | `true` | Drop stale async results. |
| `blocks.rewrite-updates` | `true` | Rewrite block changes below the mask line. |
| `reveal.enabled` | `true` | Reveal blocks the player can actually see. |
| `reveal.dig-radius` | `3` | Reveal bubble on break/place, bounded by line of sight. |
| `reveal.ambient-radius` | `3` | Reveal bubble around the player. |
| `reveal.ambient-interval-ticks` | `10` | Ambient reveal interval. |
| `reveal.ttl-seconds` | `300` | How long a revealed position stays visible. |
| `reveal.max-positions` | `8192` | Per-player revealed position cap. |
| `entities.enabled` | `true` | Master switch for entity visibility. |
| `entities.interval-ticks` | `2` | Non-player entity check interval. |
| `entities.max-distance` | `64` | Scan radius. |
| `entities.checks-per-tick` | `400` | Per-player entity budget. |
| `entities.line-of-sight` | `true` | Extra `hasLineOfSight` check. |
| `entities.packet-level` | `true` | Filter spawn/metadata/equipment packets. Safety-critical. |
| `entities.players` | `true` | Hide players behind walls from other players. |
| `entities.tile-entities` | `true` | Tile entity filtering. Safety-critical. |
| `entities.raycast` | `true` | Raycast instead of trusting the mask line alone. Safety-critical. |
| `entities.hide.monsters` | `true` | Hide monsters. |
| `entities.hide.animals` | `true` | Hide animals. |
| `entities.hide.items` | `true` | Hide items and experience orbs. |
| `entities.hide.misc` | `true` | Hide armor stands, frames, displays, boats, minecarts. |
| `debug` | `false` | Admin-only diagnostics. Keep off in production. |

Safety-critical keys are forced to `true` with a warning if they are set to `false`.
`chunks.ignored-worlds` is an explicit list; it does not disable masking globally.

### Paper anti-xray

Run Paper anti-xray with `engine-mode: 1`. `engine-mode: 2` replaces real blocks with
fake ores and is incompatible with a packet-level masker. AtlanticaVeil checks
`config/paper-world-defaults.yml` and each world's `paper-world.yml` on startup and
logs a warning when `engine-mode: 2` is found.

## Commands and permissions

| Command | Permission | Default |
|---|---|---|
| `/veil`, `/veil status` | `veil.command` | everyone |
| `/veil stats` | `veil.admin` | op |
| `/veil reload` | `veil.admin` | op |
| `/veil debug` | `veil.admin` | op |

`/veil debug` toggles verbose logging for the current session. Debug logs are for
admins; they never print chest contents.

PLHide: allow `/veil` and `/veil status` for the default group, block
`/veil stats`, `/veil reload` and `/veil debug`. LuckPerms: `veil.command=true` and
`veil.admin=false` for default, both `true` for admins.

## Folia and Leaf parallel world ticking

- The packet path never touches Bukkit worlds. It reads an immutable `WorldInfo`
  snapshot from `SessionRegistry`.
- Per-player reveal and visibility run on the player's entity scheduler, never on
  `Bukkit.getScheduler()`.
- Chunk rebuilds are scheduled on the owning region scheduler.
- Unknown sessions and unknown surfaces fail closed: the packet is cancelled and a
  registration or rebuild is queued.
- Verified startup on Paper 26.3, Folia 26.3-28 and Leaf 26.3-28 with parallel world
  ticking enabled (8 threads). With no client connected there is no TPS/MSPT load
  claim to make.

## Tests

```
./gradlew test        # Windows: gradlew.bat test
./gradlew build
```

60 unit tests cover the surface classifier (water, lava, ice, leaves, logs, kelp,
seagrass, snow, air, solid terrain), the mask formula (depth 0/1/4, surface at
`minY`, fixed Nether, End), the masker (missing/empty sections, full/partial
sections, lower-y boundary, negative Y, deep copy, no input mutation, ocean water
preservation, buried chest/spawner and tile-entity removal), cache generations and
TTL, session registration, the section factory (solid/empty/filled palette, counts,
fluid counts, invalid state ids, modern wire round-trip), the chunk packet validator
(null section, wrong section count, empty heightmaps, out-of-world tile entity,
unknown state id, invalid block count), the safe solid fallback, config parsing and
log throttling.

The jar is `build/libs/AtlanticaVeil-1.2.1.jar`.

## Limits

- Mobs, items and other non-player entities are re-checked every
  `entities.interval-ticks` (default 2); their first spawn packet is blocked, but a
  mob that moves behind a wall can remain visible for up to two ticks. Players are
  checked every tick.
- Masking is a visibility layer, not a replacement for server-side permissions or
  anti-cheat. A modified client still sees the masked world, not the real one.
- Chunk masking costs one surface scan per chunk and one section copy per changed
  chunk. The cache and generation checks keep it off the hot path after warm-up.
- Reveal is deliberately conservative. If a ray is blocked, the block stays hidden.

## License

MIT. See `LICENSE` and `NOTICE.md`.

This is a clean-room implementation. No AGPLv3 code from PlayerCulling or
RaycastedAntiESP was copied; those projects were used only as a list of known
attacks. RayTraceAntiXray (MIT) is credited as prior art. The source is
<https://github.com/Atlanticaproject/AtlanticaVeil>.
