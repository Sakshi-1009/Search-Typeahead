import './HashRing.css'

const NODE_COLORS = {
  'redis-node1:6379': 'var(--node-a)',
  'redis-node2:6379': 'var(--node-b)',
  'redis-node3:6379': 'var(--node-c)',
}

const NODE_LABELS = {
  'redis-node1:6379': 'NODE A',
  'redis-node2:6379': 'NODE B',
  'redis-node3:6379': 'NODE C',
}

// Deterministic pseudo-angle so the same node always renders at the same
// position on the ring across re-renders (purely illustrative — the real
// ring lives in the backend's ConsistentHashRing).
const NODE_ANGLES = {
  'redis-node1:6379': 35,
  'redis-node2:6379': 162,
  'redis-node3:6379': 278,
}

export default function HashRing({ debugInfo, loading }) {
  const ownerNode = debugInfo?.ownerNode
  const hit = debugInfo?.hit

  return (
    <div className="hashring">
      <svg viewBox="0 0 200 200" className="hashring__svg" aria-hidden="true">
        <circle cx="100" cy="100" r="78" className="hashring__track" />
        {Object.entries(NODE_ANGLES).map(([node, angle]) => {
          const rad = (angle * Math.PI) / 180
          const x = 100 + 78 * Math.cos(rad)
          const y = 100 + 78 * Math.sin(rad)
          const isActive = node === ownerNode
          return (
            <g key={node}>
              <circle
                cx={x}
                cy={y}
                r={isActive ? 11 : 7}
                fill={NODE_COLORS[node]}
                opacity={isActive ? 1 : 0.35}
                className={isActive ? 'hashring__node hashring__node--active' : 'hashring__node'}
              />
              {isActive && (
                <circle cx={x} cy={y} r="11" fill="none" stroke={NODE_COLORS[node]}
                  strokeWidth="1.5" className="hashring__pulse" />
              )}
            </g>
          )
        })}
        {ownerNode && (
          <line
            x1="100" y1="100"
            x2={100 + 78 * Math.cos((NODE_ANGLES[ownerNode] * Math.PI) / 180)}
            y2={100 + 78 * Math.sin((NODE_ANGLES[ownerNode] * Math.PI) / 180)}
            stroke={NODE_COLORS[ownerNode]}
            strokeWidth="1"
            strokeDasharray="3 3"
            opacity="0.6"
          />
        )}
        <circle cx="100" cy="100" r="3" fill="var(--ink-dim)" />
      </svg>

      <div className="hashring__readout">
        <div className="hashring__row">
          <span className="hashring__label">key</span>
          <span className="hashring__value">{debugInfo?.cacheKey || '—'}</span>
        </div>
        <div className="hashring__row">
          <span className="hashring__label">routed to</span>
          <span className="hashring__value" style={{ color: ownerNode ? NODE_COLORS[ownerNode] : undefined }}>
            {ownerNode ? NODE_LABELS[ownerNode] : '—'}
          </span>
        </div>
        <div className="hashring__row">
          <span className="hashring__label">result</span>
          <span className={`hashring__badge ${loading ? 'hashring__badge--pending' : hit ? 'hashring__badge--hit' : 'hashring__badge--miss'}`}>
            {loading ? 'ROUTING…' : hit ? 'CACHE HIT' : debugInfo ? 'CACHE MISS' : '—'}
          </span>
        </div>
      </div>
    </div>
  )
}
