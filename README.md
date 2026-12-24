# Hub Memory Graph

A super-lightweight graph of hub free memory and CPU load for Hubitat Elevation. One Groovy app, no child apps, no external libraries, no virtual device, and no CDN calls.

It reads the hub's own `/hub/advanced/freeOSMemoryHistory` (Free OS memory, Free Java memory and 5-minute CPU load, sampled every 5 minutes) and merges it into one rolling CSV in File Manager (`hub_mem_graph.csv`) once an hour, so history survives reboots. Reboots are marked automatically. Charts are self-contained inline SVG served from an OAuth endpoint, so they drop straight into a Hubitat Dashboard **Image** tile (local or cloud).

## Features

- Free OS memory (MB), Free Java memory (MB) and 5-minute CPU load, any combination on one chart
- `mem` + `cpu` (or `mem,java,cpu`): memory on the left axis (MB), CPU load on its own right axis
- Both Y axes use the same 5 intervals (6 tick lines), so the left and right ticks line up on the same gridlines; each axis has a rotated label (`MB`, or `5m CPU load` for CPU only; right axis `5m CPU load (4 cores)`)
- Memory axis starts at 0 by default (`yzero=0` zooms to the data range); optional `ymin`/`ymax`/`cpumax`
- Automatic reboot markers
- Optional warning line, dark or light theme, custom size and title
- **Chart Builder & Preview** on the app page: pick metrics, range, theme and size, see the preview, and copy the Local or Cloud URL for a dashboard tile
- Low wear: one File Manager write per save interval (30 / 60 / 120 minutes), configurable retention (default 30 days), and a read-error guard that never overwrites history after a failed read
- Hourly saves are non-blocking (`asynchttpGet`); chart requests merge the latest 5-minute samples without writing

## Install

**Hubitat Package Manager:** Install > From a URL, then paste:
`https://raw.githubusercontent.com/cummingsrob/hubitat-memory-graph/main/packageManifest.json`

**Manual:**
1. On the hub, go to **Developer tools > Apps Code > New App**, paste the contents of [`HubMemoryGraph.groovy`](https://raw.githubusercontent.com/cummingsrob/hubitat-memory-graph/main/HubMemoryGraph.groovy), and click **Save**.
2. Click **OAuth** at the top of the code editor, enable OAuth, and click **Update**.
3. Go to **Apps > Add User App > Hub Memory Graph** and click **Done**. The first sync imports the memory history since the last reboot.
4. Reopen **Apps > Hub Memory Graph** to use the Chart Builder and copy tile URLs.

## Dashboard tiles

Add an **Image** tile to a dashboard and paste the Local URL (local dashboards) or Cloud URL (cloud dashboards) from the app page. Change the chart by editing the query parameters.

## Query parameters

| Parameter | Values | Default |
|---|---|---|
| `metric` | `mem`, `java`, `cpu`, or comma-separated, e.g. `mem,java`, `mem,cpu`, `mem,java,cpu` | `mem` |
| `range` | `24h`, `7d`, `30d`, `all`, or any `<N>h` / `<N>d` (e.g. `12h`, `3d`) | `24h` |
| `warn` | Warning line on the left axis (MB, or CPU load when `metric=cpu`) | none |
| `reboots` | `1` or `0` | `1` |
| `theme` | `dark` or `light` | `dark` |
| `w`, `h` | Width and height in pixels (240..2400) | `800`, `360` |
| `title` | Custom chart title | metric + range |
| `yzero` | `1` = memory axis starts at 0; `0` = zoom to the data range | `1` |
| `ymin`, `ymax` | Explicit left-axis minimum / maximum (optional) | auto |
| `cpumax` | CPU axis ceiling, e.g. `1` or `2`, so a boot spike does not flatten normal readings; values above it are clipped at the top of the plot (optional) | auto |

Parameter names are case-insensitive.

Examples (append after `?access_token=...` with `&`):

- `metric=mem&range=24h`
- `metric=mem,cpu&range=7d`
- `metric=mem,java,cpu&range=24h&warn=200`
- `metric=cpu&range=7d&theme=light&w=600&h=300`
- `metric=mem,cpu&range=all&cpumax=1`
- `metric=mem&range=7d&yzero=0`

## Notes

- `freeOSMemoryHistory` resets on every reboot; `hub_mem_graph.csv` keeps the older history up to the retention limit.
- Removing the app leaves `hub_mem_graph.csv` in File Manager. Delete it there if you no longer want the history.
- The 5-minute CPU value is the hub's load average, not a percentage.
- On a 4-core hub (C-7 / C-8), a 5-minute CPU load of `1.0` means about one core fully busy and `4.0` means all four cores saturated. Normal readings are usually well under `1`, so `cpumax=1` or `cpumax=2` keeps a boot-time spike from flattening the rest of the line.

## Author

Rob Cummings
