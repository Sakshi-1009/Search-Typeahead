import { useEffect, useRef, useState } from 'react'
import { fetchSuggestions, fetchCacheDebug, submitSearch } from '../api'
import { useDebouncedValue } from '../useDebouncedValue'
import './SearchBox.css'

export default function SearchBox({ recencyAware, onDebugUpdate, onSearchSubmitted }) {
  const [input, setInput] = useState('')
  const [suggestions, setSuggestions] = useState([])
  const [highlightedIndex, setHighlightedIndex] = useState(-1)
  const [isOpen, setIsOpen] = useState(false)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState(null)
  const [submitMessage, setSubmitMessage] = useState(null)

  const abortRef = useRef(null)
  const debouncedInput = useDebouncedValue(input, 220)

  useEffect(() => {
    const prefix = debouncedInput.trim()

    if (!prefix) {
      setSuggestions([])
      setIsOpen(false)
      setError(null)
      onDebugUpdate(null, false)
      return
    }

    if (abortRef.current) abortRef.current.abort()
    const controller = new AbortController()
    abortRef.current = controller

    setLoading(true)
    setError(null)
    onDebugUpdate(null, true)

    fetchSuggestions(prefix, recencyAware, controller.signal)
      .then((data) => {
        setSuggestions(data.suggestions || [])
        setIsOpen(true)
        setHighlightedIndex(-1)
        // Note: this is a second request purely to power the live hash-ring
        // visualization (GET /cache/debug) for demo/teaching purposes. A
        // production client would not make this extra call - it exists so
        // cache routing/hit-miss state is observable in the UI in real time.
        // return fetchCacheDebug(prefix.slice(0, 3), recencyAware)
        return Promise.resolve(null)
      })
      .then((debug) => onDebugUpdate(debug, false))
      .catch((err) => {
        if (err.name === 'AbortError') return
        setError('Could not reach suggestions service. Check that the backend is running.')
        setSuggestions([])
        onDebugUpdate(null, false)
      })
      .finally(() => setLoading(false))

    return () => controller.abort()
  }, [debouncedInput, recencyAware])

  function handleKeyDown(e) {
    if (!isOpen || suggestions.length === 0) {
      if (e.key === 'Enter') handleSubmit(input)
      return
    }

    if (e.key === 'ArrowDown') {
      e.preventDefault()
      setHighlightedIndex((i) => Math.min(i + 1, suggestions.length - 1))
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      setHighlightedIndex((i) => Math.max(i - 1, -1))
    } else if (e.key === 'Enter') {
      e.preventDefault()
      const chosen = highlightedIndex >= 0 ? suggestions[highlightedIndex].query : input
      handleSubmit(chosen)
    } else if (e.key === 'Escape') {
      setIsOpen(false)
    }
  }

  async function handleSubmit(query) {
    const trimmed = (query || '').trim()
    if (!trimmed) return
    setInput(trimmed)
    setIsOpen(false)
    setSubmitMessage(null)
    try {
      const res = await submitSearch(trimmed)
      setSubmitMessage(res.message)
      onSearchSubmitted?.(trimmed)
    } catch (err) {
      setSubmitMessage(null)
      setError('Search submission failed. Backend may be unreachable.')
    }
  }

  return (
    <div className="searchbox">
      <div className="searchbox__inputrow">
        <span className="searchbox__prompt">$</span>
        <input
          className="searchbox__input"
          type="text"
          value={input}
          placeholder="start typing a query…"
          onChange={(e) => { setInput(e.target.value); setSubmitMessage(null) }}
          onKeyDown={handleKeyDown}
          onFocus={() => suggestions.length > 0 && setIsOpen(true)}
          aria-label="Search"
          aria-autocomplete="list"
          aria-expanded={isOpen}
          autoComplete="off"
        />
        <button className="searchbox__button" onClick={() => handleSubmit(input)}>
          search
        </button>
      </div>

      {loading && <div className="searchbox__status searchbox__status--loading">fetching suggestions…</div>}
      {error && <div className="searchbox__status searchbox__status--error">⚠ {error}</div>}
      {submitMessage && !error && (
        <div className="searchbox__status searchbox__status--ok">→ backend responded: "{submitMessage}"</div>
      )}

      {isOpen && suggestions.length > 0 && (
        <ul className="searchbox__dropdown" role="listbox">
          {suggestions.map((s, i) => (
            <li
              key={s.query}
              role="option"
              aria-selected={i === highlightedIndex}
              className={`searchbox__item ${i === highlightedIndex ? 'searchbox__item--active' : ''}`}
              onMouseEnter={() => setHighlightedIndex(i)}
              onMouseDown={(e) => { e.preventDefault(); handleSubmit(s.query) }}
            >
              <span className="searchbox__item-query">{s.query}</span>
              <span className="searchbox__item-count">{s.totalCount.toLocaleString()}</span>
            </li>
          ))}
        </ul>
      )}

      {isOpen && !loading && suggestions.length === 0 && debouncedInput.trim() && !error && (
        <div className="searchbox__empty">no matches for "{debouncedInput.trim()}"</div>
      )}
    </div>
  )
}
