// Hub Memory Graph - lightweight hub memory/CPU graph. Source: /hub/advanced/freeOSMemoryHistory; persisted to File Manager hub_mem_graph.csv; chart at OAuth /chart.svg.
import java.nio.file.NoSuchFileException
import groovy.transform.Field
@Field static final String DATA_FILE = "hub_mem_graph.csv"
@Field static final String HIST_URL  = "http://127.0.0.1:8080/hub/advanced/freeOSMemoryHistory"
@Field static final String CSV_HEAD  = "epochMs,freeOS_KB,cpu5m,freeJava_KB,totalJava_KB,reboot"
@Field static final long DAY_MS = 86400000L
definition(
    name: "Hub Memory Graph",
    namespace: "robcummings",
    author: "Rob Cummings",
    description: "Lightweight hub Free OS memory, Free Java and 5-min CPU load graph (inline SVG, URL-parameter driven).",
    category: "Utility",
    iconUrl: "", iconX2Url: "", iconX3Url: "",
    importUrl: "https://raw.githubusercontent.com/cummingsrob/hubitat-memory-graph/main/HubMemoryGraph.groovy",
    oauth: [displayName: "Hub Memory Graph", displayLink: ""]
)
mappings {
    path("/chart.svg") { action: [GET: "renderChartSvg"] }
}
preferences {
    page(name: "mainPage")
}
def mainPage() {
    dynamicPage(name: "mainPage", title: "Hub Memory Graph", install: true, uninstall: true) {
        section("Settings") {
            input "retentionDays", "number", title: "Keep history (days)", defaultValue: 30, range: "1..365"
            input "flushMinutes", "enum", title: "Save to File Manager every", options: ["30": "30 minutes", "60": "60 minutes", "120": "120 minutes"], defaultValue: "60"
            input "enableDebug", "bool", title: "Enable debug logging", defaultValue: false
            input "syncNow", "button", title: "Sync Now"
        }
        if (!state.installed) {
            section { paragraph "Click <b>Done</b> to install, then reopen this page for the preview and dashboard URLs." }
            return
        }
        ensureToken()
        String qs = builderQuery()
        section("Chart Builder & Preview") {
            input "pvMem", "bool", title: "Free OS Memory (MB)", defaultValue: true, submitOnChange: true
            input "pvJava", "bool", title: "Free Java Memory (MB)", defaultValue: false, submitOnChange: true
            input "pvCpu", "bool", title: "5-min CPU Load", defaultValue: false, submitOnChange: true
            input "pvRange", "enum", title: "Range", options: ["6h", "12h", "24h", "3d", "7d", "14d", "30d", "all"], defaultValue: "24h", submitOnChange: true
            input "pvTheme", "enum", title: "Theme", options: ["dark", "light"], defaultValue: "dark", submitOnChange: true
            input "pvReboots", "bool", title: "Show reboot markers", defaultValue: true, submitOnChange: true
            input "pvWarn", "decimal", title: "Warning line (optional, e.g. 200)", required: false, submitOnChange: true
            input "pvWidth", "number", title: "Width (px)", defaultValue: 800, submitOnChange: true
            input "pvHeight", "number", title: "Height (px)", defaultValue: 360, submitOnChange: true
            input "pvTitle", "text", title: "Custom title (optional)", required: false, submitOnChange: true
            input "pvYZero", "bool", title: "Start memory Y-axis at 0", defaultValue: true, submitOnChange: true
            input "pvYMin", "decimal", title: "Left Y-axis min (optional)", required: false, submitOnChange: true
            input "pvYMax", "decimal", title: "Left Y-axis max (optional)", required: false, submitOnChange: true
            input "pvCpuMax", "decimal", title: "CPU axis max (optional, e.g. 1 or 2)", required: false, submitOnChange: true
            if (state.accessToken) {
                paragraph "<img src='/apps/api/${app.id}/chart.svg?access_token=${state.accessToken}&amp;${qs.replace('&', '&amp;')}&amp;_=${now()}' style='width:100%;max-width:${clamp(safeInt(settings.pvWidth, 800), 240, 2400)}px;height:auto' alt='Hub memory chart'/>"
                paragraph "<b>Local:</b><br><textarea readonly rows='2' style='width:100%' onclick='this.select()'>${chartUrl(true)}&amp;${qs.replace('&', '&amp;')}</textarea>"
                paragraph "<b>Cloud:</b><br><textarea readonly rows='2' style='width:100%' onclick='this.select()'>${chartUrl(false)}&amp;${qs.replace('&', '&amp;')}</textarea>"
            } else paragraph "OAuth is not enabled on this app's code, so the chart URL is unavailable. Enable OAuth in Apps Code."
            paragraph "<b>Query parameters</b> (add after <code>?</code>, join with <code>&amp;</code>):<br>" +
                "<code>metric</code> = mem (default) | java | cpu | any combination, e.g. mem,java or mem,cpu (cpu gets a right-hand axis when combined)<br>" +
                "<code>range</code> = 24h (default) | 7d | 30d | all | &lt;N&gt;h | &lt;N&gt;d<br>" +
                "<code>warn</code> = threshold line on the left axis, e.g. 200 (MB, or load for cpu only)<br>" +
                "<code>reboots</code> = 1 (default) | 0<br>" +
                "<code>theme</code> = dark (default) | light<br>" +
                "<code>w</code>, <code>h</code> = pixels, default 800 x 360 (240..2400)<br>" +
                "<code>title</code> = custom title<br>" +
                "<code>yzero</code> = 1 (default, memory axis starts at 0) | 0 (zoom to data range)<br>" +
                "<code>ymin</code>, <code>ymax</code> = explicit left axis min/max (optional)<br>" +
                "<code>cpumax</code> = CPU axis ceiling, e.g. 1 or 2, so a boot spike does not flatten normal readings (optional)<br>" +
                "Example: <code>?metric=mem,cpu&amp;range=7d&amp;warn=200&amp;theme=dark</code>"
        }
        section("Status") {
            paragraph "Stored rows: ${state.rowCount ?: 0}<br>Last save: ${fmtTime(state.lastFlush as Long)}${state.lastError ? "<br><span style='color:red'>${esc(state.lastError as String)}</span>" : ""}"
        }
    }
}
def installed() { initialize() }
def updated() { unsubscribe(); unschedule(); initialize() }
def uninstalled() { unschedule() }   // leave hub_mem_graph.csv in File Manager
def initialize() {
    state.installed = true
    subscribe(location, "systemStart", systemStartHandler)
    Integer fm = safeInt(settings.flushMinutes, 60)
    if (fm == 30) runEvery30Minutes("scheduledFlush")
    else if (fm == 120) schedule("0 ${new Date().format('m')} 0/2 * * ?", "scheduledFlush")
    else runEvery1Hour("scheduledFlush")
    ensureToken()
    syncNow()
}
def appButtonHandler(String btn) { if (btn == "syncNow") syncNow() }
def systemStartHandler(evt) {
    state.pendingReboot = now()
    runIn(120, "scheduledFlush")   // let the hub settle, then persist the reboot marker
}
def scheduledFlush() {
    try {
        asynchttpGet("flushCallback", [uri: HIST_URL, timeout: 30])
    } catch (e) {
        log.warn "Hub Memory Graph: async fetch failed (${e.message}); trying sync"
        syncNow()
    }
}
def flushCallback(resp, data) {
    String body = null
    try { if (!resp.hasError() && resp.status == 200) body = resp.getData() } catch (e) { body = null }
    if (!body) { log.warn "Hub Memory Graph: history fetch failed (${resp?.status} ${resp?.errorMessage})"; return }
    mergeAndSave(body)
}
// Sync fetch + save (Sync Now, install). Returns merged rows.
private List syncNow() {
    String body = fetchHistorySync()
    if (body == null) { state.lastError = "Could not read freeOSMemoryHistory at ${fmtTime(now())}"; return null }
    return mergeAndSave(body)
}
private String fetchHistorySync() {
    String body = null
    try {
        httpGet([uri: HIST_URL, timeout: 20, contentType: "text/plain", textParser: true]) { resp ->
            def d = resp?.data
            body = (d == null || d instanceof String) ? d : (d.respondsTo("getText") ? d.getText() : d.toString())
        }
    } catch (e) { log.warn "Hub Memory Graph: history fetch error: ${e.message}" }
    return body
}
// Reads hub_mem_graph.csv. Returns [rows: List] or null on a non-404 read error (caller must NOT write).
private Map loadStored() {
    byte[] bytes
    try {
        bytes = downloadHubFile(DATA_FILE)
    } catch (e) {
        if (isMissingFile(e)) return [rows: []]
        log.warn "Hub Memory Graph: could not read ${DATA_FILE} (${e.class.simpleName}: ${e.message}); aborting write to protect history"
        return null
    }
    if (bytes == null) return [rows: []]
    List rows = []
    new String(bytes, "UTF-8").eachLine { String ln ->
        def p = ln.split(",")
        if (p.size() >= 6 && p[0].trim().isLong()) rows << [t: p[0].trim().toLong(), mem: toD(p[1]), cpu: toD(p[2]), java: toD(p[3]), jtot: toD(p[4]), rb: p[5].trim() == "1" ? 1 : 0]
    }
    return [rows: rows]
}
private boolean isMissingFile(Throwable e) {
    for (Throwable c = e; c != null; c = c.cause) {
        String cn = c.class.name
        if (c instanceof NoSuchFileException || cn.endsWith("NoSuchFileException") || cn.endsWith("FileNotFoundException")) return true
    }
    return false
}
// Parses freeOSMemoryHistory CSV: Date/time,Free OS,5m CPU avg,Total Java,Free Java,Direct Java (MM-DD HH:mm:ss local, KB)
private List parseHistory(String csv) {
    List rows = []
    if (!csv) return rows
    TimeZone tz = location.timeZone ?: TimeZone.getDefault()
    long nowMs = now()
    Calendar yc = Calendar.getInstance(tz)
    yc.setTimeInMillis(nowMs)
    int year = yc.get(Calendar.YEAR)
    csv.eachLine { String ln ->
        def p = ln.split(",")
        if (p.size() < 5) return
        def m = (p[0].trim() =~ /^(\d{2})-(\d{2}) (\d{2}):(\d{2}):(\d{2})$/)
        if (!m.find()) return
        Calendar c = Calendar.getInstance(tz)
        c.clear()
        c.set(year, m.group(1).toInteger() - 1, m.group(2).toInteger(), m.group(3).toInteger(), m.group(4).toInteger(), m.group(5).toInteger())
        long t = c.timeInMillis
        if (t > nowMs + DAY_MS) { c.add(Calendar.YEAR, -1); t = c.timeInMillis }   // year-boundary wrap
        rows << [t: t, mem: toD(p[1]), cpu: toD(p[2]), java: toD(p[4]), jtot: toD(p[3]), rb: 0]
    }
    return rows.sort { it.t }
}
// Merge live history into stored rows, detect reboots, prune, save. Returns merged rows (unsaved copy if write aborted).
private List mergeAndSave(String body) {
    List live = parseHistory(body)
    Map stored = loadStored()
    TreeMap byT = new TreeMap()
    (stored?.rows ?: []).each { byT[it.t] = it }
    boolean firstRun = byT.isEmpty()
    live.each { r -> def old = byT[r.t]; byT[r.t] = r + [rb: old?.rb ?: 0] }
    if (live) {
        long liveStart = live.first().t
        Long prevStart = state.histStart as Long
        Long marker = null
        if (prevStart == null || firstRun) marker = liveStart
        else if (liveStart > prevStart + 60000L) marker = state.pendingReboot ? Math.min(state.pendingReboot as Long, liveStart) : liveStart
        else if (state.pendingReboot) marker = state.pendingReboot as Long
        if (marker != null) addRebootMarker(byT, marker)
    }
    long cutoff = now() - (safeInt(settings.retentionDays, 30) * DAY_MS)
    List merged = byT.values().findAll { it.t >= cutoff }
    if (stored == null) { state.lastError = "Read error on ${DATA_FILE}; save skipped ${fmtTime(now())}"; return merged }
    if (live) { state.histStart = live.first().t; state.pendingReboot = null }
    String out = CSV_HEAD + "\n" + merged.collect { "${it.t},${fmtNum(it.mem)},${fmtNum(it.cpu)},${fmtNum(it.java)},${fmtNum(it.jtot)},${it.rb}" }.join("\n") + "\n"
    try {
        uploadHubFile(DATA_FILE, out.getBytes("UTF-8"))
        state.rowCount = merged.size()
        state.lastFlush = now()
        state.lastError = null
        dbg "saved ${merged.size()} rows (${live.size()} live)"
    } catch (e) {
        log.warn "Hub Memory Graph: write failed: ${e.message}"
        state.lastError = "Write failed: ${e.message}"
    }
    return merged
}
private void addRebootMarker(TreeMap byT, long t) {
    boolean dup = byT.keySet().any { k -> Math.abs((k as Long) - t) <= 600000L && byT[k].rb == 1 }
    if (dup) return
    def near = byT[t] ?: byT.values().find { Math.abs((it.t as Long) - t) <= 600000L }
    if (near) near.rb = 1
    else byT[t] = [t: t, mem: null, cpu: null, java: null, jtot: null, rb: 1]
    dbg "reboot marker at ${fmtTime(t)}"
}
def renderChartSvg() {
    Map q = [:]
    (params ?: [:]).each { k, v -> q[k.toString().toLowerCase()] = (v instanceof String[] || v instanceof List) ? v[0]?.toString() : v?.toString() }
    // live merge (read-only) so the chart includes samples since the last save
    Map stored = loadStored()
    List live = parseHistory(fetchHistorySync())
    TreeMap byT = new TreeMap()
    (stored?.rows ?: []).each { byT[it.t] = it }
    live.each { r -> def old = byT[r.t]; byT[r.t] = r + [rb: old?.rb ?: 0] }
    if (live && state.histStart != null && live.first().t > (state.histStart as Long) + 60000L) {
        addRebootMarker(byT, state.pendingReboot ? Math.min(state.pendingReboot as Long, live.first().t) : live.first().t)
    }
    String svg
    try {
        svg = buildSvg(byT.values() as List, q)
    } catch (e) {
        log.error "Hub Memory Graph: chart render error: ${e}"
        svg = "<svg xmlns='http://www.w3.org/2000/svg' width='800' height='360'><rect width='800' height='360' fill='#1e2430'/><text x='400' y='180' fill='#e5e7eb' font-size='18' text-anchor='middle'>Chart error - see hub logs</text></svg>"
    }
    return render(contentType: "image/svg+xml; charset=utf-8", data: svg, headers: ["Cache-Control": "no-cache, no-store"])
}
private String buildSvg(List all, Map q) {
    int w = clamp(safeInt(q.w, 800), 240, 2400), h = clamp(safeInt(q.h, 360), 240, 2400)
    boolean light = (q.theme ?: "dark").toLowerCase() == "light"
    String bg = light ? "#ffffff" : "#1e2430", fg = light ? "#1f2937" : "#e5e7eb", sub = light ? "#6b7280" : "#94a3b8"
    String grid = light ? "#e5e7eb" : "#334155", warnC = "#ef4444", rbC = light ? "#9ca3af" : "#64748b"
    Map colors = [mem: light ? "#2563eb" : "#38bdf8", java: light ? "#d97706" : "#fbbf24", cpu: light ? "#059669" : "#34d399"]
    Map names = [mem: "Free OS (MB)", java: "Free Java (MB)", cpu: "5m CPU load"]
    List metrics = (q.metric ?: "mem").toLowerCase().split(",").collect { it.trim() }.findAll { it in ["mem", "cpu", "java"] }.unique()
    if (!metrics) metrics = ["mem"]
    metrics = ["mem", "java", "cpu"].findAll { metrics.contains(it) }   // stable order
    boolean isCpu = metrics == ["cpu"]
    boolean dual = metrics.contains("cpu") && metrics.size() > 1
    List leftM = dual ? metrics.findAll { it != "cpu" } : metrics
    if (dual) colors.cpu = light ? "#d97706" : "#f59e0b"
    long nowMs = now()
    String range = (q.range ?: "24h").toLowerCase().trim()
    long span = parseRange(range)
    long t1 = nowMs
    long t0 = span < 0 ? ((all ? all.first().t : nowMs - DAY_MS) as long) : nowMs - span
    if (t1 - t0 < 60000L) t0 = t1 - 60000L
    List rows = all.findAll { it.t >= t0 && it.t <= t1 + 60000L }
    List reboots = (q.reboots ?: "1") != "0" ? rows.findAll { it.rb == 1 } : []
    String title = q.title ? esc(q.title.take(80)) : esc(metrics.collect { names[it] }.join(" & ") + " - " + rangeLabel(range))
    String head = "<svg xmlns='http://www.w3.org/2000/svg' width='${w}' height='${h}' viewBox='0 0 ${w} ${h}' font-family='system-ui, -apple-system, Segoe UI, Roboto, sans-serif'>" +
                  "<rect width='${w}' height='${h}' fill='${bg}'/>"
    double L = 72, R = dual ? 74 : 16, T = 44, B = 40   // extra room for the rotated axis labels
    double pw = w - L - R, ph = h - T - B
    List data = rows.findAll { r -> metrics.any { r[it] != null } }
    if (!data) return head + "<text x='${w / 2}' y='26' fill='${fg}' font-size='16' text-anchor='middle'>${title}</text>" +
        "<text x='${w / 2}' y='${h / 2}' fill='${sub}' font-size='18' text-anchor='middle'>No data in range</text></svg>"
    def val = { r, m -> r[m] == null ? null : (m == "cpu" ? (r[m] as double) : (r[m] as double) / 1024.0) }
    List vals = []
    leftM.each { m -> data.each { r -> def v = val(r, m); if (v != null) vals << v } }
    Double warn = toD(q.warn)
    if (warn != null) vals << warn
    double vmin = vals.min() as double, vmax = vals.max() as double
    int divs = 5   // both Y axes use 5 intervals (6 tick lines) so the ticks line up
    Double pYMin = toD(q.ymin), pYMax = toD(q.ymax)
    if (pYMin != null && pYMax != null && pYMax <= pYMin) { pYMin = null; pYMax = null }   // ignore an inverted range
    Double cpuCap = toD(q.cpumax)
    if (cpuCap != null && cpuCap <= 0) cpuCap = null
    boolean yzero = (q.yzero ?: "1").trim() != "0"
    Double leftCap = pYMax != null ? pYMax : (isCpu ? cpuCap : null)   // cpu-only: cpumax (or ymax) caps the left axis
    double lo, hi, step
    if (pYMin != null && leftCap != null) {
        lo = pYMin; hi = leftCap; step = (hi - lo) / divs
    } else if (leftCap != null) {
        hi = leftCap
        lo = (pYMin != null) ? pYMin : ((isCpu || yzero) ? 0 : Math.min(vmin - Math.max((vmax - vmin) * 0.08, isCpu ? 0.1 : 5), hi - 1e-9))
        if (lo >= hi) lo = hi - 1
        step = (hi - lo) / divs
    } else if (pYMin != null) {
        lo = pYMin
        double top = Math.max(vmax * 1.05, lo + (isCpu ? 0.1 : 1))
        step = niceStepUp((top - lo) / divs)
        hi = lo + step * divs
    } else if (isCpu || yzero) {
        lo = 0
        step = niceStepUp(Math.max(vmax * 1.05, isCpu ? 0.5 : 1) / divs)
        hi = step * divs
    } else {
        double pad = Math.max((vmax - vmin) * 0.08, 5)
        double a = Math.max(0, vmin - pad), b = vmax + pad
        step = niceStepUp((b - a) / divs)
        lo = Math.floor(a / step + 1e-9) * step
        int guard = 0
        while (lo + step * divs < b - 1e-9 && guard++ < 40) { step = nextNice(step); lo = Math.floor(a / step + 1e-9) * step }
        hi = lo + step * divs
    }
    // right axis (cpu) scale when combined with memory: always starts at 0, same number of intervals as the left axis
    double rlo = 0, rhi = 1, rstep = 1
    if (dual) {
        List cv = data.findAll { it.cpu != null }.collect { it.cpu as double }
        double cmax = cv ? (cv.max() as double) : 1
        if (cpuCap != null) { rhi = cpuCap; rstep = rhi / divs }
        else { rstep = niceStepUp(Math.max(cmax * 1.05, 0.5) / divs); rhi = rstep * divs }
    }
    def X = { long t -> L + (t - t0) * pw / (t1 - t0) }
    def Y = { double v -> T + ph - (v - lo) * ph / (hi - lo) }
    def YR = { double v -> T + ph - (v - rlo) * ph / (rhi - rlo) }
    StringBuilder s = new StringBuilder(head)
    s << "<text x='${f(L)}' y='26' fill='${fg}' font-size='16' font-weight='600'>${title}</text>"
    for (int i = 0; i <= divs; i++) {
        double v = lo + step * i
        double y = T + ph - ph * i / divs
        s << "<line x1='${f(L)}' y1='${f(y)}' x2='${f(L + pw)}' y2='${f(y)}' stroke='${grid}' stroke-width='1'/>"
        s << "<text x='${f(L - 6)}' y='${f(y + 4)}' fill='${sub}' font-size='11' text-anchor='end'>${axisNum(v, step)}</text>"
    }
    String leftLabel = isCpu ? "5m CPU load" : "MB"
    s << "<text transform='rotate(-90 14 ${f(T + ph / 2)})' x='14' y='${f(T + ph / 2)}' fill='${sub}' font-size='11' text-anchor='middle'>${leftLabel}</text>"
    int nx = clamp((pw / 110) as int, 2, 8)
    long dur = t1 - t0
    String pat = dur <= 2 * DAY_MS ? "HH:mm" : (dur <= 8 * DAY_MS ? "M/d HH:mm" : "M/d")
    TimeZone tz = location.timeZone ?: TimeZone.getDefault()
    for (int i = 0; i <= nx; i++) {
        long t = t0 + ((dur * i / nx) as long)
        double x = X(t)
        String anchor = i == 0 ? "start" : (i == nx ? "end" : "middle")
        s << "<line x1='${f(x)}' y1='${f(T + ph)}' x2='${f(x)}' y2='${f(T + ph + 4)}' stroke='${sub}'/>"
        s << "<text x='${f(x)}' y='${f(T + ph + 18)}' fill='${sub}' font-size='11' text-anchor='${anchor}'>${new Date(t).format(pat, tz)}</text>"
    }
    s << "<line x1='${f(L)}' y1='${f(T + ph)}' x2='${f(L + pw)}' y2='${f(T + ph)}' stroke='${sub}'/>"
    if (dual) {
        String cc = colors.cpu
        double rx = L + pw
        s << "<line x1='${f(rx)}' y1='${f(T)}' x2='${f(rx)}' y2='${f(T + ph)}' stroke='${cc}' stroke-opacity='0.6'/>"
        for (int i = 0; i <= divs; i++) {
            double v = rlo + rstep * i
            double y = T + ph - ph * i / divs   // same Y as left tick i
            s << "<line x1='${f(rx)}' y1='${f(y)}' x2='${f(rx + 4)}' y2='${f(y)}' stroke='${cc}'/>"
            s << "<text x='${f(rx + 7)}' y='${f(y + 4)}' fill='${cc}' font-size='11' text-anchor='start'>${axisNum(v, rstep)}</text>"
        }
        s << "<text transform='rotate(-90 ${f(w - 10)} ${f(T + ph / 2)})' x='${f(w - 10)}' y='${f(T + ph / 2)}' fill='${cc}' font-size='11' text-anchor='middle'>5m CPU load (4 cores)</text>"
    }
    s << "<defs><clipPath id='hmgPlot'><rect x='${f(L)}' y='${f(T - 2)}' width='${f(pw)}' height='${f(ph + 3)}'/></clipPath></defs>"
    s << "<g clip-path='url(#hmgPlot)'>"
    reboots.each { r ->
        double x = X(r.t as long)
        s << "<line x1='${f(x)}' y1='${f(T)}' x2='${f(x)}' y2='${f(T + ph)}' stroke='${rbC}' stroke-width='1' stroke-dasharray='3,3'/>"
        s << "<text x='${f(x + 3)}' y='${f(T + ph - 6)}' fill='${rbC}' font-size='10'>Reboot</text>"
    }
    if (warn != null) {
        double y = Y(warn)
        s << "<line x1='${f(L)}' y1='${f(y)}' x2='${f(L + pw)}' y2='${f(y)}' stroke='${warnC}' stroke-width='1.5' stroke-dasharray='6,4'/>"
        s << "<text x='${f(L + pw - 4)}' y='${f(y - 4)}' fill='${warnC}' font-size='11' text-anchor='end'>warn ${axisNum(warn, 0.01)}</text>"
    }
    int maxPts = Math.max(60, (pw * 1.5) as int)
    metrics.each { m ->
        List pts = downsample(data.findAll { it[m] != null }, m, maxPts)
        String pl = pts.collect { "${f(X(it.t as long))},${f((dual && m == 'cpu') ? YR(it.cpu as double) : Y(val(it, m) as double))}" }.join(" ")
        if (metrics.size() == 1 && pts.size() > 1) {
            s << "<polygon points='${f(X(pts.first().t as long))},${f(T + ph)} ${pl} ${f(X(pts.last().t as long))},${f(T + ph)}' fill='${colors[m]}' fill-opacity='0.15'/>"
        }
        s << "<polyline points='${pl}' fill='none' stroke='${colors[m]}' stroke-width='2' stroke-linejoin='round' stroke-linecap='round'/>"
    }
    s << "</g>"
    String m0 = metrics[0]
    List v0 = data.findAll { it[m0] != null }
    List allV = v0.collect { val(it, m0) as double }
    String unit = isCpu ? "" : " MB"
    String stats = "Now ${fmt1(val(v0.last(), m0) as double)}${unit}  Min ${fmt1(allV.min() as double)}  Max ${fmt1(allV.max() as double)}"
    if (metrics.size() > 1) stats = metrics.collect { m ->
        def lv = data.findAll { it[m] != null }
        if (!lv) return ""
        double v = val(lv.last(), m) as double
        m == "cpu" ? "CPU ${String.format('%.2f', v)}" : "${m == 'java' ? 'Java' : 'RAM'} ${fmt1(v)} MB"
    }.findAll { it }.join(" | ")
    s << "<text x='${f(L + pw)}' y='26' fill='${sub}' font-size='12' text-anchor='end'>${stats}</text>"
    if (metrics.size() > 1) {
        double lx = L + 8
        metrics.each { m ->
            s << "<rect x='${f(lx)}' y='${f(T + 6)}' width='12' height='4' fill='${colors[m]}'/>"
            s << "<text x='${f(lx + 16)}' y='${f(T + 12)}' fill='${fg}' font-size='11'>${names[m]}</text>"
            lx += 16 + names[m].size() * 6.5 + 14
        }
    }
    s << "</svg>"
    return s.toString()
}
private List downsample(List pts, String m, int maxPts) {
    if (pts.size() <= maxPts) return pts
    int buckets = Math.max(1, (maxPts / 2) as int)
    long a = pts.first().t as long, b = pts.last().t as long
    double span = Math.max(1, b - a)
    List out = []
    int i = 0
    for (int k = 0; k < buckets; k++) {
        double e = a + span * (k + 1) / buckets
        def mn = null, mx = null
        while (i < pts.size() && ((pts[i].t as long) <= e || k == buckets - 1)) {
            def p = pts[i++]
            if (mn == null || (p[m] as double) < (mn[m] as double)) mn = p
            if (mx == null || (p[m] as double) > (mx[m] as double)) mx = p
        }
        if (mn != null) {
            if ((mn.t as long) <= (mx.t as long)) { out << mn; if (!mx.is(mn)) out << mx }
            else { out << mx; out << mn }
        }
    }
    return out
}
private long parseRange(String r) {
    if (r == "all") return -1
    def m = (r =~ /^(\d{1,4})([hd])$/)
    if (!m.find()) return DAY_MS
    long n = Math.max(1, m.group(1).toLong())
    return m.group(2) == "h" ? n * 3600000L : n * DAY_MS
}
private String rangeLabel(String r) {
    if (r == "all") return "all history"
    def m = (r =~ /^(\d{1,4})([hd])$/)
    if (!m.find()) return "last 24h"
    return "last ${m.group(1)}${m.group(2)}"
}
private double niceStep(double raw) {
    if (raw <= 0) return 1
    double mag = Math.pow(10, Math.floor(Math.log10(raw)))
    double n = raw / mag
    return (n <= 1 ? 1 : n <= 2 ? 2 : n <= 5 ? 5 : 10) * mag
}
// Nice step (1, 2, 2.5, 5 x 10^n) rounded UP, so divs steps always cover the target.
private double niceStepUp(double raw) {
    if (!(raw > 0)) return 1
    double mag = Math.pow(10, Math.floor(Math.log10(raw)))
    double n = raw / mag
    double m = n <= 1 + 1e-9 ? 1 : n <= 2 + 1e-9 ? 2 : n <= 2.5 + 1e-9 ? 2.5 : n <= 5 + 1e-9 ? 5 : 10
    return m * mag
}
private double nextNice(double step) {
    double mag = Math.pow(10, Math.floor(Math.log10(step)))
    double n = step / mag
    double m = n < 1 - 1e-9 ? 1 : n < 2 - 1e-9 ? 2 : n < 2.5 - 1e-9 ? 2.5 : n < 5 - 1e-9 ? 5 : n < 10 - 1e-9 ? 10 : 20
    return m * mag
}
// Query string from the Chart Builder inputs; always explicit so pasted tile URLs stay frozen.
private boolean flag(Object v, boolean d) { v == null ? d : v.toString().equalsIgnoreCase("true") }
private String builderQuery() {
    List m = []
    if (flag(settings.pvMem, true)) m << "mem"
    if (flag(settings.pvJava, false)) m << "java"
    if (flag(settings.pvCpu, false)) m << "cpu"
    if (!m) m << "mem"
    String qs = "metric=${m.join(',')}&range=${settings.pvRange ?: '24h'}&theme=${settings.pvTheme ?: 'dark'}" +
        "&reboots=${flag(settings.pvReboots, true) ? 1 : 0}" +
        "&w=${clamp(safeInt(settings.pvWidth, 800), 240, 2400)}&h=${clamp(safeInt(settings.pvHeight, 360), 240, 2400)}"
    if (toD(settings.pvWarn) != null) qs += "&warn=${fmtNum(toD(settings.pvWarn))}"
    if (settings.pvTitle?.toString()?.trim()) qs += "&title=${URLEncoder.encode(settings.pvTitle.toString().trim().take(80), 'UTF-8')}"
    if (!flag(settings.pvYZero, true)) qs += "&yzero=0"
    if (toD(settings.pvYMin) != null) qs += "&ymin=${fmtNum(toD(settings.pvYMin))}"
    if (toD(settings.pvYMax) != null) qs += "&ymax=${fmtNum(toD(settings.pvYMax))}"
    if (toD(settings.pvCpuMax) != null && toD(settings.pvCpuMax) > 0) qs += "&cpumax=${fmtNum(toD(settings.pvCpuMax))}"
    return qs
}
private void ensureToken() {
    if (state.accessToken) return
    try { createAccessToken() } catch (e) { log.warn "Hub Memory Graph: could not create access token (OAuth enabled?): ${e.message}" }
}
private String chartUrl(boolean local) { "${local ? getFullLocalApiServerUrl() : getFullApiServerUrl()}/chart.svg?access_token=${state.accessToken}" }
private void dbg(String msg) { if (settings.enableDebug) log.debug "Hub Memory Graph: ${msg}" }
private String fmtTime(Long t) { t ? new Date(t).format("M/d h:mm a", location.timeZone ?: TimeZone.getDefault()) : "never" }
private Double toD(Object v) { try { String s = v?.toString()?.trim(); return s ? Double.parseDouble(s) : null } catch (e) { return null } }
private int safeInt(Object v, int d) { try { return v == null ? d : (v.toString().trim() as BigDecimal).intValue() } catch (e) { return d } }
private int clamp(int v, int lo, int hi) { Math.max(lo, Math.min(hi, v)) }
private String fmtNum(Object v) { v == null ? "" : BigDecimal.valueOf(v as double).setScale(2, BigDecimal.ROUND_HALF_UP).stripTrailingZeros().toPlainString() }
private String fmt1(double v) { String.format("%.1f", v) }
private String f(double v) { String.format("%.1f", v) }
private String axisNum(double v, double step) {
    if (Math.abs(v) < 1e-9) v = 0
    double a = Math.abs(step)
    if (Math.abs(a - Math.round(a)) < 1e-9) return String.format("%.0f", v)
    if (Math.abs(a * 10 - Math.round(a * 10)) < 1e-9) return String.format("%.1f", v)
    return String.format("%.2f", v)
}
private String esc(String s) { (s ?: "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace('"', "&quot;").replace("'", "&#39;") }
