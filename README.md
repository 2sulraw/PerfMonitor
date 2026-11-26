# PerfMonitor

Performance monitoring, lag inspection, and safe entity cleanup for Paper servers.

PerfMonitor gives server operators a quick view of TPS, MSPT, memory, chunks, entities, dropped items, XP orbs, and per-world load. It includes an inventory GUI, a click-to-teleport lag inspector, a per-player action-bar HUD, and safe cleanup tools for old dropped items and XP orbs.

Current release: **0.0.1**

## Features

- TPS and MSPT monitoring, with real MSPT when Spark is installed
- Memory, loaded chunks, entity counts, dropped items, XP orbs, and worst tick gap
- Per-world entity and chunk statistics
- Inventory GUI with live stats and refresh
- Lag Inspector showing the top 10 chunks and entity types, with click-to-teleport
- Safe cleanup of dropped items and XP orbs older than the configured age
- Force cleanup with confirmation in the GUI
- Per-player action-bar HUD
- Optional Spark integration
- LuckPerms-compatible permission nodes

## Requirements

- Paper 26.3+ (built against the Spigot API 26.3)
- Java 25
- Spark is optional, but recommended for real MSPT data

## Installation

1. Download `PerfMonitor-0.0.1.jar` from the GitHub Releases page.
2. Place it in your server's `plugins/` directory.
3. Restart the server.
4. Optionally install Spark for MSPT support.
5. Configure `plugins/PerfMonitor/config.yml` if needed.
6. Grant permissions to your staff or permission groups.

## Commands

| Command | Description |
| --- | --- |
| `/perfmonitor` | Show the performance report |
| `/perfmonitor report` | Show the performance report |
| `/perfmonitor clean` | Remove old dropped items and XP orbs |
| `/perfmonitor clean force` | Remove all dropped items and XP orbs |
| `/perfmonitor gui` | Open the performance GUI (players only) |
| `/perfmonitor help` | Show command help |

The old `/perf` and `/perfg` commands are not part of this release.

## Permissions

All permissions default to `op`.

| Permission | Description |
| --- | --- |
| `perfmonitor.use` | Base access: report, GUI, and HUD |
| `perfmonitor.report` | Use the report command |
| `perfmonitor.gui` | Open the performance GUI |
| `perfmonitor.gui.inspect` | Open the Lag Inspector |
| `perfmonitor.hud` | Toggle the per-player HUD |
| `perfmonitor.clean` | Run normal cleanup |
| `perfmonitor.clean.force` | Run force cleanup |
| `perfmonitor.admin` | Full access, including the Lag Inspector and force cleanup |
| `perfmonitor.*` | Wildcard access to all PerfMonitor permissions |

`perfmonitor.use` does **not** grant `perfmonitor.gui.inspect` or cleanup permissions. The Lag Inspector requires `perfmonitor.gui.inspect` explicitly. The GUI's clean button performs a force clean and requires `perfmonitor.clean.force`.

## Configuration

```yaml
monitor:
  enabled: true
  warn-tps: 15.0
  warn-interval-seconds: 30
  log-worst-gap: true
auto-clean:
  enabled: false
  interval-seconds: 300
  item-max-age-seconds: 300
  remove-xp-orbs: true
```

- `monitor.enabled` — enable periodic TPS warnings
- `monitor.warn-tps` — TPS threshold for warnings
- `monitor.warn-interval-seconds` — seconds between warnings
- `monitor.log-worst-gap` — log the worst tick gap
- `auto-clean.enabled` — enable scheduled cleanup
- `auto-clean.interval-seconds` — seconds between cleanup runs
- `auto-clean.item-max-age-seconds` — minimum age before an item or orb is removed
- `auto-clean.remove-xp-orbs` — include XP orbs in cleanup

## Building

Requires JDK 25 and Maven 3.9+.

```bash
mvn clean package
```

The plugin jar is written to `target/PerfMonitor.jar`.

## Notes

- The Lag Inspector is a heuristic based on chunk and entity density, not actual tick time.
- Spark is loaded as an optional soft dependency. Without Spark, TPS monitoring still works, but MSPT is unavailable.
- This is an early `0.0.1` release. Please report issues with server logs and reproduction steps.
