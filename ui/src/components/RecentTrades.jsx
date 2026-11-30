import { useMemo } from 'react';
import { formatPrice, formatQty, formatTime, shortId } from '../hooks/useTrading';
import { SYMBOL_CONFIG } from '../utils/mockMarketData';

export default function RecentTrades({ trades, activeSymbol, onSelectTrade }) {
  // If no trades exist yet, provide simulated initial fills
  const displayTrades = useMemo(() => {
    const filtered = (trades || []).filter(
      t => !activeSymbol || t.symbol === activeSymbol
    );

    if (filtered.length > 0) return filtered;

    const basePrice = SYMBOL_CONFIG[activeSymbol]?.basePrice || 180;
    const now = Date.now();
    const mockFills = [];

    for (let i = 8; i >= 1; i--) {
      const price = basePrice + (Math.sin(i) * 0.45);
      const isBuy = i % 2 === 0;
      mockFills.push({
        tradeId: `mock-${activeSymbol}-${i}`,
        symbol: activeSymbol,
        side: isBuy ? 'BUY' : 'SELL',
        price: parseFloat(price.toFixed(2)),
        quantity: 15 * i,
        timestamp: new Date(now - i * 15000).toISOString(),
      });
    }

    return mockFills;
  }, [trades, activeSymbol]);

  return (
    <div className="trade-ticker">
      <div className="panel-header-compact">
        <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
          <span className="panel-title-text">MARKET TRADES &amp; ACTIVITY</span>
          <span className="panel-badge-pill">{activeSymbol}</span>
        </div>
        <span className="mono" style={{ fontSize: '10px', color: 'var(--text-muted)' }}>
          {displayTrades.length} executions
        </span>
      </div>

      <div className="orderbook-columns-header" style={{ gridTemplateColumns: '70px 60px 1fr 1fr 65px' }}>
        <span>Time</span>
        <span>Side</span>
        <span style={{ textAlign: 'right' }}>Price (USD)</span>
        <span style={{ textAlign: 'right' }}>Size</span>
        <span style={{ textAlign: 'center' }}>Audit</span>
      </div>

      <div style={{ flex: 1, overflowY: 'auto' }}>
        {displayTrades.map((t, i) => {
          const side = t.side || (t.buyOrderId ? 'BUY' : 'SELL');
          return (
            <div
              key={t.tradeId || `${t.timestamp}-${i}`}
              className="trade-row"
              style={{ gridTemplateColumns: '70px 60px 1fr 1fr 65px' }}
            >
              <span className="mono" style={{ color: 'var(--text-muted)' }}>
                {formatTime(t.timestamp)}
              </span>
              <span>
                <span className={`side-badge ${side.toLowerCase()}`}>
                  {side}
                </span>
              </span>
              <span
                className="mono"
                style={{
                  textAlign: 'right',
                  fontWeight: 600,
                  color: side === 'BUY' ? 'var(--bull)' : 'var(--bear)',
                }}
              >
                ${formatPrice(t.price)}
              </span>
              <span className="mono" style={{ textAlign: 'right', color: 'var(--text-secondary)' }}>
                {formatQty(t.quantity || t.qty)}
              </span>
              <span style={{ textAlign: 'center' }}>
                <button
                  type="button"
                  onClick={() => onSelectTrade?.(t)}
                  title="Inspect Double-Entry ACID Ledger"
                  style={{
                    background: 'var(--accent-bg)',
                    border: '1px solid var(--border-accent)',
                    color: 'var(--accent-light)',
                    borderRadius: '4px',
                    padding: '2px 7px',
                    fontSize: '10px',
                    fontWeight: 700,
                    cursor: 'pointer',
                    fontFamily: 'var(--font-mono)',
                    transition: 'all 120ms ease',
                  }}
                >
                  ACID
                </button>
              </span>
            </div>
          );
        })}
      </div>
    </div>
  );
}
