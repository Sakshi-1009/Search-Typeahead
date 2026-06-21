import { useEffect, useState } from 'react'
import { fetchTrending } from '../api'
import './Trending.css'

export default function Trending({ refreshSignal }) {
  const [items, setItems] = useState([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)

  useEffect(() => {
    setLoading(true)
    fetchTrending(10)
      .then((data) => { setItems(data.trending || []); setError(null) })
      .catch(() => setError('Trending data unavailable.'))
      .finally(() => setLoading(false))
  }, [refreshSignal])

  return (
    <div className="trending">
      <div className="trending__header">
        <span className="trending__title">trending now</span>
        <span className="trending__hint">total_count + recent_count × boost</span>
      </div>

      {loading && <div className="trending__status">loading…</div>}
      {error && <div className="trending__status trending__status--error">⚠ {error}</div>}

      {!loading && !error && (
        <ol className="trending__list">
          {items.map((item, i) => (
            <li key={item.query} className="trending__item">
              <span className="trending__rank">{String(i + 1).padStart(2, '0')}</span>
              <span className="trending__query">{item.query}</span>
              <span className="trending__score">{item.score.toLocaleString()}</span>
            </li>
          ))}
          {items.length === 0 && <div className="trending__status">no data yet</div>}
        </ol>
      )}
    </div>
  )
}
