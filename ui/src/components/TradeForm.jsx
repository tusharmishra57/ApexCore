import { useState, useEffect, useCallback } from 'react';
import { submitOrder, getPosition } from '../services/api';
import { formatPrice } from '../hooks/useTrading';
import { SYMBOL_CONFIG } from '../utils/mockMarketData';
import { useAuth } from '../context/AuthContext';

export default function TradeForm({ symbol, onOrderSubmitted, addToast, onOpenLogin }) {
  const { user, isAuthenticated } = useAuth();

  const [side, setSide] = useState('BUY');
  const [orderType, setOrderType] = useState('LIMIT');
  const defaultPrice = SYMBOL_CONFIG[symbol]?.basePrice || 180;
  const [price, setPrice] = useState(String(defaultPrice));
  const [quantity, setQuantity] = useState('50');
  const [submitting, setSubmitting] = useState(false);
  const [position, setPosition] = useState({ heldQuantity: 0, reservedQuantity: 0, availableQuantity: 0 });
  const [positionLoading, setPositionLoading] = useState(false);

  // Fetch live trader position for this instrument
  const loadPosition = useCallback(async () => {
    if (!symbol) return;
    try {
      setPositionLoading(true);
      const pos = await getPosition(symbol, user?.username);
      if (pos) {
        setPosition({
          heldQuantity: parseFloat(pos.heldQuantity) || 0,
          reservedQuantity: parseFloat(pos.reservedQuantity) || 0,
          availableQuantity: parseFloat(pos.availableQuantity) || 0,
        });
      }
    } catch (err) {
      console.warn('Could not fetch position for', symbol, err);
    } finally {
      setPositionLoading(false);
    }
  }, [symbol, user?.username]);

  useEffect(() => {
    loadPosition();
    const interval = setInterval(loadPosition, 2500);
    return () => clearInterval(interval);
  }, [loadPosition]);

  const numPrice = parseFloat(price) || 0;
  const numQty = parseFloat(quantity) || 0;
  const notional = (orderType === 'MARKET' ? defaultPrice : numPrice) * numQty;

  const heldQty = Number(position.heldQuantity || 0);
  const reservedQty = Number(position.reservedQuantity || 0);
  const availableQty = Number(position.availableQuantity || 0);

  // Guardrail check: Short-Selling is strictly prohibited
  const isShortViolation = side === 'SELL' && numQty > availableQty;

  const canSubmit = symbol &&
    numQty > 0 &&
    (orderType === 'MARKET' || numPrice > 0) &&
    !submitting &&
    !isShortViolation;

  async function handleSubmit(e) {
    e.preventDefault();

    if (!isAuthenticated) {
      addToast?.('Authentication required: Sign in to execute institutional orders', 'warning', 3500);
      onOpenLogin?.();
      return;
    }

    if (side === 'SELL' && numQty > availableQty) {
      addToast?.(
        `Short-Selling Guardrail: Cannot sell ${numQty} shares of ${symbol}. You hold ${heldQty} shares (${availableQty} available). Naked shorting is prohibited.`,
        'error',
        5000
      );
      return;
    }

    if (!canSubmit) return;

    setSubmitting(true);
    try {
      const orderData = {
        symbol: symbol.toUpperCase(),
        side,
        orderType,
        quantity: numQty,
        traderId: user?.username || 'trader1',
        ...(orderType === 'LIMIT' ? { price: numPrice } : {}),
      };

      const result = await submitOrder(orderData);
      addToast?.(
        `${side} ${numQty} ${symbol} @ ${orderType === 'MARKET' ? 'MARKET' : '$' + formatPrice(numPrice)} accepted by matching engine`,
        'success'
      );
      // Refresh local position immediately
      await loadPosition();
      onOrderSubmitted?.(result);
    } catch (err) {
      addToast?.(err.message || 'Order rejected by risk guardrails', 'error', 5000);
      await loadPosition();
    } finally {
      setSubmitting(false);
    }
  }

  // Expose setter for orderbook price click
  if (typeof window !== 'undefined') {
    window.__apexSetTradePrice = (p) => {
      setPrice(String(p));
      setOrderType('LIMIT');
    };
  }

  return (
    <div className="order-entry-panel">
      <div className="panel-header-compact">
        <span className="panel-title-text">ORDER ENTRY</span>
        <span className="panel-badge-pill">{symbol}</span>
      </div>

      {/* Trader Identity / Auth Pill */}
      {isAuthenticated && user ? (
        <div className="trader-auth-banner authenticated">
          <div className="trader-auth-left">
            <span className="trader-status-pip" />
            <span className="trader-auth-name">{user.fullName}</span>
            <span className={`trader-role-chip role-${user.role.toLowerCase()}`}>{user.role}</span>
          </div>
          <div className="trader-auth-right mono">
            ${(Number(user.buyingPower || 0) / 1_000_000).toFixed(1)}M PWR
          </div>
        </div>
      ) : (
        <div
          className="trader-auth-banner unauthenticated"
          onClick={onOpenLogin}
          role="button"
          tabIndex={0}
          title="Click to sign in to institutional trading terminal"
        >
          <div className="trader-auth-left">
            <span className="trader-auth-lock">🔒</span>
            <span className="trader-auth-prompt">Sign in to execute orders</span>
          </div>
          <span className="trader-auth-signin-link">Sign In ↗</span>
        </div>
      )}

      {/* Live Trader Inventory / Position Badge */}
      <div className="trader-position-banner">
        <div className="position-info-left">
          <span className="position-icon">📊</span>
          <span className="position-title">INVENTORY:</span>
          <span className={`position-badge mono ${heldQty > 0 ? 'long' : 'flat'}`}>
            {heldQty > 0 ? `${heldQty} SHS LONG` : '0 SHS (FLAT)'}
          </span>
          {reservedQty > 0 && (
            <span className="position-locked mono" title="Shares tied up in resting sell orders">
              ({reservedQty} locked)
            </span>
          )}
        </div>
        <div className="position-info-right mono">
          <span className="avail-label">AVAILABLE:</span>
          <span className={`avail-value ${availableQty > 0 ? 'positive' : 'zero'}`}>
            {availableQty} SHS
          </span>
        </div>
      </div>

      {/* Side Selector (BUY / SELL) */}
      <div className="trade-side-switch">
        <button
          type="button"
          className={`side-btn buy ${side === 'BUY' ? 'active' : ''}`}
          onClick={() => setSide('BUY')}
        >
          BUY {symbol}
        </button>
        <button
          type="button"
          className={`side-btn sell ${side === 'SELL' ? 'active' : ''}`}
          onClick={() => setSide('SELL')}
        >
          SELL {symbol}
        </button>
      </div>

      <form className="order-entry-form" onSubmit={handleSubmit}>
        {/* Order Type Toggle */}
        <div className="form-row">
          <label className="form-label-compact">ORDER TYPE</label>
          <div className="order-type-tabs">
            <button
              type="button"
              className={`type-tab ${orderType === 'LIMIT' ? 'active' : ''}`}
              onClick={() => setOrderType('LIMIT')}
            >
              LIMIT
            </button>
            <button
              type="button"
              className={`type-tab ${orderType === 'MARKET' ? 'active' : ''}`}
              onClick={() => setOrderType('MARKET')}
            >
              MARKET
            </button>
          </div>
        </div>

        {/* Limit Price */}
        {orderType === 'LIMIT' && (
          <div className="form-row">
            <label className="form-label-compact">LIMIT PRICE (USD)</label>
            <div className="input-group-addon">
              <span className="addon-symbol">$</span>
              <input
                type="number"
                className="input-field mono"
                value={price}
                onChange={e => setPrice(e.target.value)}
                placeholder="0.00"
                step="0.01"
                min="0.01"
                required
              />
            </div>
          </div>
        )}

        {/* Quantity */}
        <div className="form-row">
          <div className="form-label-row">
            <label className="form-label-compact">QUANTITY (SHARES)</label>
            {side === 'SELL' && (
              <span className="sell-cap-hint mono">
                MAX: <strong className={availableQty === 0 ? 'zero-warn' : ''}>{availableQty} SHS</strong>
              </span>
            )}
          </div>
          <div className={`input-group-addon ${isShortViolation ? 'input-error' : ''}`}>
            <input
              type="number"
              className="input-field mono"
              value={quantity}
              onChange={e => setQuantity(e.target.value)}
              placeholder="Shares"
              step="1"
              min="1"
              required
            />
            <span className="addon-unit">SHS</span>
          </div>
        </div>

        {/* Quick Quantity Chips */}
        <div className="quick-qty-row">
          {side === 'BUY' ? (
            [10, 25, 50, 100, 250].map(q => (
              <button
                key={q}
                type="button"
                className={`quick-qty-chip ${numQty === q ? 'selected' : ''}`}
                onClick={() => setQuantity(String(q))}
              >
                {q}
              </button>
            ))
          ) : (
            <>
              {availableQty > 0 ? (
                <>
                  {[0.25, 0.5, 0.75].map(pct => {
                    const q = Math.max(1, Math.floor(availableQty * pct));
                    return (
                      <button
                        key={pct}
                        type="button"
                        className={`quick-qty-chip ${numQty === q ? 'selected' : ''}`}
                        onClick={() => setQuantity(String(q))}
                      >
                        {pct * 100}%
                      </button>
                    );
                  })}
                  <button
                    type="button"
                    className={`quick-qty-chip max-chip ${numQty === availableQty ? 'selected' : ''}`}
                    onClick={() => setQuantity(String(availableQty))}
                  >
                    MAX ({availableQty})
                  </button>
                </>
              ) : (
                <div className="no-shares-chip-notice mono">0 SHARES AVAILABLE TO SELL</div>
              )}
            </>
          )}
        </div>

        {/* Pre-Trade Short-Selling Guardrail Warning Banner */}
        {isShortViolation && (
          <div className="short-sell-guardrail-alert">
            <div className="alert-header">
              <span className="alert-badge">🛡️ RISK GUARDRAIL VIOLATION</span>
            </div>
            <div className="alert-body">
              {availableQty === 0 ? (
                <span>
                  You hold <strong>0 available shares</strong> of <strong>{symbol}</strong>. Naked short selling is strictly prohibited by pre-trade risk controls.
                </span>
              ) : (
                <span>
                  Sell quantity of <strong>{numQty}</strong> exceeds your available position of <strong>{availableQty} shares</strong> ({heldQty} held, {reservedQty} locked in open orders).
                </span>
              )}
            </div>
            {availableQty > 0 && (
              <button
                type="button"
                className="clamp-btn"
                onClick={() => setQuantity(String(availableQty))}
              >
                Clamp to Max Available ({availableQty} SHS) ↵
              </button>
            )}
          </div>
        )}

        {/* Live Order Notional Summary Card */}
        <div className="order-summary-box">
          <div className="summary-line">
            <span className="summary-label">Estimated Notional</span>
            <span className="summary-value mono">${formatPrice(notional)}</span>
          </div>
          <div className="summary-line">
            <span className="summary-label">Routing Fee</span>
            <span className="summary-value free mono">0.00 USD (FREE)</span>
          </div>
          <div className="summary-line">
            <span className="summary-label">Risk Guardrails</span>
            <span className={`summary-value ${isShortViolation ? 'blocked mono' : 'safe'}`}>
              {isShortViolation ? '⛔ INSUFFICIENT INVENTORY' : '✓ PASSED'}
            </span>
          </div>
        </div>

        {/* Submit Execution Button */}
        <button
          type="submit"
          className={`execute-order-btn ${side.toLowerCase()} ${isShortViolation ? 'blocked' : ''}`}
          disabled={!canSubmit && isAuthenticated}
        >
          {submitting
            ? 'ROUTING THROUGH GUARDRAILS…'
            : !isAuthenticated
            ? '🔐 SIGN IN TO EXECUTE ORDER'
            : isShortViolation
            ? `🛡️ BLOCKED: EXCEEDS ${availableQty} AVAILABLE SHARES`
            : `${side} ${numQty > 0 ? numQty : ''} ${symbol} ${orderType === 'LIMIT' ? '@ $' + formatPrice(numPrice) : '@ MKT'}`}
        </button>
      </form>
    </div>
  );
}
