// Dependency-free SVG charts. Everything renders from real server data passed
// in as props — no invented state, no animation-only decoration. Every chart
// exposes a text alternative (role="img" + aria-label) and a legend so meaning
// never depends on color alone.

export interface Segment {
  label: string
  value: number
  /** any CSS color, e.g. 'var(--ok)' */
  color: string
}

function cleanTotal(segments: Segment[]): number {
  return segments.reduce((a, s) => a + Math.max(0, s.value), 0)
}

// Ring chart for status distribution. Center shows the grand total.
export function Donut({
  segments, size = 168, thickness = 20, centerLabel = 'total',
}: {
  segments: Segment[]; size?: number; thickness?: number; centerLabel?: string
}) {
  const total = cleanTotal(segments)
  const r = (size - thickness) / 2
  const c = 2 * Math.PI * r
  let offset = 0
  const shown = segments.filter((s) => s.value > 0)
  return (
    <div className="donut-wrap">
      <svg
        className="chart" width={size} height={size} viewBox={`0 0 ${size} ${size}`}
        role="img" aria-label={segments.map((s) => `${s.label}: ${s.value}`).join(', ') || 'no data'}
      >
        <circle cx={size / 2} cy={size / 2} r={r} fill="none" stroke="var(--mute-bg)" strokeWidth={thickness} />
        {total > 0 && shown.map((s, i) => {
          const len = (s.value / total) * c
          const dash = `${len} ${c - len}`
          const el = (
            <circle
              key={i} cx={size / 2} cy={size / 2} r={r} fill="none"
              stroke={s.color} strokeWidth={thickness}
              strokeDasharray={dash} strokeDashoffset={-offset}
              transform={`rotate(-90 ${size / 2} ${size / 2})`} strokeLinecap="butt"
            />
          )
          offset += len
          return el
        })}
        <text x="50%" y="47%" textAnchor="middle" style={{ fill: 'var(--ink)', fontSize: 24, fontWeight: 700 }}>{total}</text>
        <text x="50%" y="60%" textAnchor="middle">{centerLabel}</text>
      </svg>
      <div className="legend" style={{ flexDirection: 'column', gap: 8, marginTop: 0 }}>
        {segments.map((s) => (
          <span key={s.label}>
            <i style={{ background: s.color }} />{s.label} <b style={{ color: 'var(--ink)', marginLeft: 4 }}>{s.value}</b>
          </span>
        ))}
      </div>
    </div>
  )
}

export interface TrendPoint { label: string; ok: number; bad: number; warn: number }

// Stacked throughput bars: succeeded / pending / failed per time bucket.
export function TrendChart({ points, height = 150 }: { points: TrendPoint[]; height?: number }) {
  const max = Math.max(1, ...points.map((p) => p.ok + p.warn + p.bad))
  const gap = 6
  const barW = 100 / Math.max(1, points.length)
  const innerH = height - 22
  return (
    <svg
      className="chart" viewBox={`0 0 100 ${height}`} preserveAspectRatio="none" height={height}
      role="img" aria-label={points.map((p) => `${p.label}: ${p.ok} succeeded, ${p.bad} failed`).join('; ')}
    >
      {points.map((p, i) => {
        const x = i * barW
        const w = barW - gap * (100 / 400)
        const total = p.ok + p.warn + p.bad
        const scale = ((total / max) * innerH) / Math.max(1, total)
        const okH = p.ok * scale
        const warnH = p.warn * scale
        const badH = p.bad * scale
        const okY = innerH - okH
        const warnY = okY - warnH
        const badY = warnY - badH
        return (
          <g key={p.label + i}>
            {okH > 0 && <rect x={x} y={okY} width={w} height={okH} rx={2} style={{ fill: 'var(--ok)' }} />}
            {warnH > 0 && <rect x={x} y={warnY} width={w} height={warnH} rx={2} style={{ fill: 'var(--warn)' }} />}
            {badH > 0 && <rect x={x} y={badY} width={w} height={badH} rx={2} style={{ fill: 'var(--bad)' }} />}
          </g>
        )
      })}
      {points.map((p, i) => (
        (i % 2 === 0 || points.length <= 8)
          ? <text key={`t${i}`} x={i * barW + (barW - gap * (100 / 400)) / 2} y={height - 6} textAnchor="middle">{p.label}</text>
          : null
      ))}
    </svg>
  )
}

// Reference line + bars for queue depth / heartbeat age style metrics.
export function MiniTrend({ points, color = 'var(--brand)', height = 40 }: {
  points: number[]; color?: string; height?: number
}) {
  const max = Math.max(1, ...points)
  const w = 100 / Math.max(1, points.length)
  return (
    <svg className="chart" viewBox={`0 0 100 ${height}`} preserveAspectRatio="none" height={height} role="img" aria-label={`trend, peak ${max}`}>
      {points.map((v, i) => {
        const h = (v / max) * (height - 4)
        return <rect key={i} x={i * w} y={height - h} width={w - 1} height={Math.max(0, h)} rx={1} style={{ fill: color }} />
      })}
    </svg>
  )
}
