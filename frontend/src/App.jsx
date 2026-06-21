import { useState } from 'react'
import SearchBox from './components/SearchBox'
import Trending from './components/Trending'
import HashRing from './components/HashRing'
import StatsPanel from './components/StatsPanel'
import './App.css'

export default function App() {
  const [recencyAware, setRecencyAware] = useState(false)
  const [debugInfo, setDebugInfo] = useState(null)
  const [debugLoading, setDebugLoading] = useState(false)
  const [trendingRefresh, setTrendingRefresh] = useState(0)
  const [statsRefresh, setStatsRefresh] = useState(0)

  function handleDebugUpdate(debug, loading) {
    setDebugLoading(loading)
    if (debug !== null || !loading) setDebugInfo(debug)
  }

  function handleSearchSubmitted() {
    // Nudge trending to refetch after a short delay — gives the batch
    // buffer / DB a moment, though in this demo trending reads straight
    // from Postgres which only updates after a flush.
    setTimeout(() => {
      setTrendingRefresh((n) => n + 1)
      setStatsRefresh((n) => n + 1)
    }, 600)
  }

  return (
    <div className="app">
      <header className="app__header">
        <div className="app__eyebrow">Intelligent search suggestions with real-time ranking</div>
        <h1 className="app__title">search typeahead<span className="app__title-dot">.</span></h1>
        <p className="app__subtitle">
          consistent-hashed redis cache · postgres prefix index · batched writes
        </p>
      </header>

      <main className="app__grid">
        <section className="app__main">
          <div className="app__mode-toggle">
            <span className="app__mode-label">ranking mode</span>
            <div className="app__mode-buttons">
              <button
                className={`app__mode-btn ${!recencyAware ? 'app__mode-btn--active' : ''}`}
                onClick={() => setRecencyAware(false)}
              >
                basic (all-time)
              </button>
              <button
                className={`app__mode-btn ${recencyAware ? 'app__mode-btn--active' : ''}`}
                onClick={() => setRecencyAware(true)}
              >
                recency-aware
              </button>
            </div>
          </div>

          <SearchBox
            recencyAware={recencyAware}
            onDebugUpdate={handleDebugUpdate}
            onSearchSubmitted={handleSearchSubmitted}
          />

          <div className="app__ring-section">
            <div className="app__section-label">cache routing — live</div>
            <HashRing debugInfo={debugInfo} loading={debugLoading} />
          </div>
        </section>

        <aside className="app__sidebar">
          <Trending refreshSignal={trendingRefresh} />
          <StatsPanel refreshSignal={statsRefresh} />
        </aside>
      </main>

      <footer className="app__footer">
        Real-time search autocomplete with ranking and caching
      </footer>
    </div>
  )
}
