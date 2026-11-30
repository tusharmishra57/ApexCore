import { useMemo } from 'react';
import { formatPrice, formatQty } from '../hooks/useTrading';
import { generateSyntheticBook, SYMBOL_CONFIG } from '../utils/mockMarketData';

export default function OrderBook({ data, symbol, onPriceClick }) {
  const { asks, bids, spread, spreadPct } = useMemo(() => {
    let book = data;

    // Fallback to realistic synthetic depth if backend has empty book
    const hasLevels = (book?.asks?.length > 0) || (book?.bids?.length > 0);
    if (!hasLevels) {
      book = generateSyntheticBook(symbol, SYMBOL_CONFIG[symbol]?.basePrice || 180);
    }

    const rawAsks = (book.asks || [])
      .map(a => ({
        price: parseFloat(a.price != null ? a.price : a[0]),
        qty: parseFloat(a.quantity != null ? a.quantity : (a.qty != null ? a.qty : a[1])),
      }))
      .filter(a => !isNaN(a.price) && !isNaN(a.qty) && a.qty > 0)
      .sort((a, b) => a.price - b.price)
      .slice(0, 11);

    const rawBids = (book.bids || [])
      .map(b => ({
        price: parseFloat(b.price != null ? b.price : b[0]),
        qty: parseFloat(b.quantity != null ? b.quantity : (b.qty != null ? b.qty : b[1])),
      }))
      .filter(b => !isNaN(b.price) && !isNaN(b.qty) && b.qty > 0)
      .sort((a, b) => b.price - a.price)
      .slice(0, 11);

    const maxAskQty = Math.max(...rawAsks.map(a => a.qty), 1);
    const maxBidQty = Math.max(...rawBids.map(b => b.qty), 1);

    let cumAsk = 0;
    const computedAsks = rawAsks.map(a => {
      cumAsk += a.qty;
      return {
        ...a,
        total: cumAsk,
        depthPct: Math.min(100, Math.round((a.qty / maxAskQty) * 100)),
      };
    });

    let cumBid = 0;
    const computedBids = rawBids.map(b => {
      cumBid += b.qty;
      return {
        ...b,
        total: cumBid,
        depthPct: Math.min(100, Math.round((b.qty / maxBidQty) * 100)),
      };
    });

    const bestAsk = rawAsks[0]?.price;
    const bestBid = rawBids[0]?.price;
    const spreadVal = bestAsk && bestBid ? bestAsk - bestBid : null;
    const spreadPercentage = spreadVal && bestBid ? (spreadVal / bestBid) * 100 : null;

    return {
      asks: computedAsks.reverse(), // Highest ask at top, best ask near spread
      bids: computedBids,
      spread: spreadVal,
      spreadPct: spreadPercentage,
    };
  }, [data, symbol]);

  return (
    <div className="orderbook-panel">
      <div className="panel-header-compact">
        <span className="panel-title-text">ORDER BOOK</span>
        <span className="panel-badge-pill">{symbol}</span>
      </div>

      <div className="orderbook-columns-header">
        <span>Price (USD)</span>
        <span style={{ textAlign: 'right' }}>Size</span>
        <span style={{ textAlign: 'right' }}>Total</span>
      </div>

      <div className="orderbook-scroll-area">
        {/* Asks (Sells) */}
        <div className="orderbook-asks-list">
          {asks.map((level, i) => (
            <div
              key={`ask-${i}`}
              className="orderbook-row ask"
              onClick={() => onPriceClick?.(level.price)}
              title={`Click to set limit price: $${level.price}`}
            >
              <div className="depth-fill-bar" style={{ width: `${level.depthPct}%` }} />
              <span className="price-text mono">${formatPrice(level.price)}</span>
              <span className="qty-text mono">{formatQty(level.qty)}</span>
              <span className="total-text mono">{formatQty(level.total)}</span>
            </div>
          ))}
        </div>

        {/* Spread Row */}
        <div className="orderbook-mid-spread">
          <div className="spread-content">
            <span className="spread-label">SPREAD</span>
            <span className="spread-val mono">
              {spread != null ? `$${formatPrice(spread)}` : '—'}
            </span>
            {spreadPct != null && (
              <span className="spread-pct mono">
                ({spreadPct.toFixed(3)}%)
              </span>
            )}
          </div>
        </div>

        {/* Bids (Buys) */}
        <div className="orderbook-bids-list">
          {bids.map((level, i) => (
            <div
              key={`bid-${i}`}
              className="orderbook-row bid"
              onClick={() => onPriceClick?.(level.price)}
              title={`Click to set limit price: $${level.price}`}
            >
              <div className="depth-fill-bar" style={{ width: `${level.depthPct}%` }} />
              <span className="price-text mono">${formatPrice(level.price)}</span>
              <span className="qty-text mono">{formatQty(level.qty)}</span>
              <span className="total-text mono">{formatQty(level.total)}</span>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
