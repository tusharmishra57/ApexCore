import { useState } from 'react';
import { getPrediction, autoTrade } from '../services/api';
import { formatPrice } from '../hooks/useTrading';

const HEADLINE_PRESETS = [
  { label: '🚀 Record Earnings Beat', text: 'Quarterly earnings beat Wall Street estimates with 28% net income growth and record margins.' },
  { label: '⚠️ Supply Chain Disruption', text: 'Unexpected regulatory probe and severe supply chain bottleneck halts key factory production.' },
  { label: '📈 Major Analyst Upgrade', text: 'Tier-1 investment bank upgrades price target citing unprecedented cloud demand and AI tailwinds.' },
  { label: '📉 Downgrade & Slump', text: 'Analyst downgrades rating following revenue miss and executive resignations in core division.' }
];

export default function AiForecastPanel({ symbol, addToast, onOrderSubmitted }) {
  const [headline, setHeadline] = useState(HEADLINE_PRESETS[0].text);
  const [tradeQuantity, setTradeQuantity] = useState('10');
  const [loading, setLoading] = useState(false);
  const [autoTrading, setAutoTrading] = useState(false);
  const [forecast, setForecast] = useState(null);
  const [guardrailResult, setGuardrailResult] = useState(null);

  // Helper to construct simulated OHLCV bars for the request
  const buildForecastRequest = () => {
    const basePrice = 180.0;
    const now = new Date();
    const bars = [];
    for (let i = 20; i >= 0; i--) {
      const d = new Date(now.getTime() - i * 86400000);
      const close = basePrice + (Math.sin(i / 3) * 5) + (Math.random() * 2 - 1);
      bars.push({
        date: d.toISOString().split('T')[0],
        Open: close - 0.5,
        High: close + 1.2,
        Low: close - 1.0,
        Close: close,
        Volume: 45000000 + Math.random() * 10000000
      });
    }

    return {
      ticker: symbol || 'AAPL',
      bars,
      headlines: [headline]
    };
  };

  const handlePredict = async () => {
    setLoading(true);
    setGuardrailResult(null);
    try {
      const req = buildForecastRequest();
      const res = await getPrediction(req);
      setForecast(res);
      addToast?.(`AI Forecast scored for ${req.ticker}: ${res.signal} (${(res.confidence * 100).toFixed(1)}% conf)`, 'info');
    } catch (err) {
      addToast?.(err.message, 'error');
    } finally {
      setLoading(false);
    }
  };

  const handleAutoTrade = async () => {
    setAutoTrading(true);
    try {
      const req = buildForecastRequest();
      const res = await autoTrade(req, parseFloat(tradeQuantity) || 10);
      setGuardrailResult(res);

      if (res.actionTaken === 'ORDER_SUBMITTED') {
        addToast?.(`AI Auto-Trade executed: Order ${res.order?.orderId?.slice(0, 8) || 'accepted'} passed all guardrails!`, 'success');
        onOrderSubmitted?.(res.order);
      } else if (res.actionTaken === 'BLOCKED_BY_AI_GUARDRAIL') {
        addToast?.(`Safety Guardrail Blocked Trade: ${res.reason}`, 'warning');
      }
    } catch (err) {
      addToast?.(err.message, 'error');
    } finally {
      setAutoTrading(false);
    }
  };

  const confidencePct = forecast ? Math.round(forecast.confidence * 100) : 0;
  const sentimentScore = forecast?.sentiment_score != null ? forecast.sentiment_score : 0;

  return (
    <div className="panel" style={{ height: '100%' }}>
      <div className="panel-header">
        <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
          <span className="panel-title">AI & NLP Forecasting Pipeline</span>
          <span className="panel-badge" style={{ background: 'rgba(168, 85, 247, 0.2)', color: '#c084fc' }}>
            XGBoost + VADER
          </span>
        </div>
      </div>

      <div className="panel-body" style={{ display: 'grid', gridTemplateColumns: '1.2fr 1fr', gap: '16px' }}>
        {/* Left: Input & Headlines */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
          <div>
            <label className="form-label">News Headline / Sentiment Input</label>
            <textarea
              className="form-input"
              rows={3}
              value={headline}
              onChange={e => setHeadline(e.target.value)}
              placeholder="Paste financial news headline..."
              style={{ resize: 'none', fontFamily: 'var(--font-sans)', fontSize: '12px', lineHeight: 1.4 }}
            />
          </div>

          {/* Quick Presets */}
          <div>
            <div className="form-label" style={{ marginBottom: '6px' }}>Quick Scenario Presets</div>
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: '6px' }}>
              {HEADLINE_PRESETS.map((p, idx) => (
                <button
                  key={idx}
                  type="button"
                  className="symbol-chip"
                  style={{ fontSize: '10px', padding: '3px 8px' }}
                  onClick={() => setHeadline(p.text)}
                >
                  {p.label}
                </button>
              ))}
            </div>
          </div>

          {/* Buttons */}
          <div style={{ display: 'flex', gap: '8px', marginTop: 'auto' }}>
            <button
              type="button"
              className="btn-submit"
              style={{
                flex: 1,
                background: 'linear-gradient(135deg, #6366f1, #8b5cf6)',
                color: 'white',
                marginTop: 0,
                padding: '10px',
                fontSize: '11px'
              }}
              onClick={handlePredict}
              disabled={loading || autoTrading}
            >
              {loading ? 'Evaluating Model…' : 'Generate AI Forecast'}
            </button>

            <button
              type="button"
              className="btn-submit"
              style={{
                flex: 1,
                background: 'linear-gradient(135deg, #0ea5e9, #059669)',
                color: 'white',
                marginTop: 0,
                padding: '10px',
                fontSize: '11px'
              }}
              onClick={handleAutoTrade}
              disabled={loading || autoTrading}
              title="Runs forecast through Pre-Trade Risk Engine & AI Confidence Guardrails before routing to matching engine"
            >
              {autoTrading ? 'Checking Guardrails…' : 'Execute Auto-Trade'}
            </button>
          </div>
        </div>

        {/* Right: Model Output & Guardrails */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
          {forecast ? (
            <div className="forecast-card" style={{ flex: 1, justifyContent: 'space-between' }}>
              <div>
                <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                  <span className="text-muted" style={{ fontSize: '11px', textTransform: 'uppercase', letterSpacing: '0.05em' }}>
                    Model Signal ({forecast.ticker})
                  </span>
                  <span
                    className={`forecast-signal ${forecast.isBuy?.() || forecast.signal === 'BUY' ? 'bullish' : forecast.isSell?.() || forecast.signal === 'SELL' ? 'bearish' : 'neutral'}`}
                  >
                    {forecast.signal}
                  </span>
                </div>

                <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '12px', marginTop: '12px' }}>
                  <div>
                    <div className="text-muted" style={{ fontSize: '10px' }}>TARGET PREDICTION</div>
                    <div className="mono" style={{ fontSize: '20px', fontWeight: 800, color: 'var(--text-primary)' }}>
                      ${formatPrice(forecast.prediction)}
                    </div>
                  </div>
                  <div>
                    <div className="text-muted" style={{ fontSize: '10px' }}>VADER SENTIMENT</div>
                    <div
                      className="mono"
                      style={{
                        fontSize: '20px',
                        fontWeight: 800,
                        color: sentimentScore > 0 ? 'var(--bull)' : sentimentScore < 0 ? 'var(--bear)' : 'var(--text-muted)'
                      }}
                    >
                      {sentimentScore > 0 ? `+${sentimentScore.toFixed(2)}` : sentimentScore.toFixed(2)}
                    </div>
                  </div>
                </div>

                <div style={{ marginTop: '12px' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: '10px', marginBottom: '4px' }}>
                    <span className="text-muted">CONFIDENCE PROBABILITY</span>
                    <span className="mono" style={{ fontWeight: 700, color: confidencePct >= 65 ? 'var(--bull)' : 'var(--warning)' }}>
                      {confidencePct}%
                    </span>
                  </div>
                  <div className="confidence-bar">
                    <div
                      className="confidence-fill"
                      style={{
                        width: `${confidencePct}%`,
                        background: confidencePct >= 65
                          ? 'linear-gradient(90deg, #10b981, #22c55e)'
                          : 'linear-gradient(90deg, #f59e0b, #ef4444)'
                      }}
                    />
                  </div>
                </div>
              </div>

              {/* Guardrail Response Audit */}
              {guardrailResult && (
                <div
                  style={{
                    padding: '8px 12px',
                    borderRadius: 'var(--radius-sm)',
                    fontSize: '11px',
                    border: '1px solid',
                    borderColor: guardrailResult.actionTaken === 'ORDER_SUBMITTED' ? 'var(--bull)' : 'var(--warning)',
                    background: guardrailResult.actionTaken === 'ORDER_SUBMITTED' ? 'var(--bull-bg)' : 'var(--warning-bg)',
                    color: guardrailResult.actionTaken === 'ORDER_SUBMITTED' ? 'var(--bull)' : 'var(--warning)',
                    marginTop: '8px'
                  }}
                >
                  <div style={{ fontWeight: 700 }}>
                    {guardrailResult.actionTaken === 'ORDER_SUBMITTED' ? '🛡️ Guardrail Status: APPROVED' : '⛔ Guardrail Status: BLOCKED'}
                  </div>
                  <div style={{ fontSize: '10px', marginTop: '2px', color: 'var(--text-primary)' }}>
                    {guardrailResult.actionTaken === 'ORDER_SUBMITTED'
                      ? `Filled on Matching Engine • Notional: $${formatPrice(guardrailResult.notionalValue)}`
                      : guardrailResult.reason}
                  </div>
                </div>
              )}
            </div>
          ) : (
            <div className="empty-state" style={{ height: '100%', padding: '20px' }}>
              <div className="empty-state-icon">🤖</div>
              <div className="empty-state-text">
                Select a headline or choose a preset and click "Generate AI Forecast" to score sentiment and generate directional alpha.
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  );
}
