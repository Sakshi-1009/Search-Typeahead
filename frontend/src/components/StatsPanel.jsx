import { useEffect, useState } from 'react'
import { fetchCacheStats, fetchBatchStats } from '../api'
import './StatsPanel.css'

export default function StatsPanel({ refreshSignal }) {
  const [cacheStats, setCacheStats] = useState({ hits: 0, misses: 0, hitRate: 0 })
  const [batchStats, setBatchStats] = useState({
    totalSearchesReceived: 0,
    totalDbWritesIssued: 0,
    totalFlushes: 0,
    currentBufferSize: 0,
  })
  const [error, setError] = useState(null)

  useEffect(() => {
    let active = true

    async function loadStats() {
      try {
        const [cacheData, batchData] = await Promise.all([
          fetchCacheStats(),
          fetchBatchStats(),
        ])
        if (active) {
          setCacheStats(cacheData)
          setBatchStats(batchData)
          setError(null)
        }
      } catch (err) {
        if (active) {
          setError('Metrics unavailable')
        }
      }
    }

    loadStats()

    // Poll for real-time stats updates
    const interval = setInterval(loadStats, 2000)

    return () => {
      active = false
      clearInterval(interval)
    }
  }, [refreshSignal])

  const { hits, misses, hitRate } = cacheStats
  const { totalSearchesReceived, totalDbWritesIssued, totalFlushes, currentBufferSize } = batchStats

  const reduction =
    totalSearchesReceived > totalDbWritesIssued
      ? ((totalSearchesReceived - totalDbWritesIssued) / totalSearchesReceived) * 100
      : 0

  return (
    <div className="stats-panel">
      <div className="stats-panel__header">
        <span className="stats-panel__title">system metrics</span>
        <span className="stats-panel__live">● live</span>
      </div>

      {error ? (
        <div className="stats-panel__error">⚠ {error}</div>
      ) : (
        <div className="stats-panel__grid">
          {/* Cache Stats */}
          <div className="stats-panel__section">
            <div className="stats-panel__section-title">Cache routing</div>
            <div className="stats-panel__metric">
              <span className="stats-panel__metric-label">Hit Rate</span>
              <span className="stats-panel__metric-value stats-panel__metric-value--hit">
                {(hitRate * 100).toFixed(1)}%
              </span>
            </div>
            <div className="stats-panel__submetric">
              <span>Hits: {hits}</span>
              <span>Misses: {misses}</span>
            </div>
          </div>

          {/* Batch Write Stats */}
          <div className="stats-panel__section">
            <div className="stats-panel__section-title">Batch database writes</div>
            <div className="stats-panel__metric">
              <span className="stats-panel__metric-label">Write Reduction</span>
              <span className="stats-panel__metric-value stats-panel__metric-value--reduction">
                {reduction.toFixed(1)}%
              </span>
            </div>
            <div className="stats-panel__row">
              <span className="stats-panel__label">Searches:</span>
              <span className="stats-panel__val">{totalSearchesReceived}</span>
            </div>
            <div className="stats-panel__row">
              <span className="stats-panel__label">DB Writes:</span>
              <span className="stats-panel__val">{totalDbWritesIssued}</span>
            </div>
            <div className="stats-panel__row">
              <span className="stats-panel__label">Buffer Size:</span>
              <span className="stats-panel__val stats-panel__val--warn">{currentBufferSize}</span>
            </div>
            <div className="stats-panel__row">
              <span className="stats-panel__label">Flushes:</span>
              <span className="stats-panel__val">{totalFlushes}</span>
            </div>
          </div>
        </div>
      )}
    </div>
  )
}
