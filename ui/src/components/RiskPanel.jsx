import { useState, useEffect } from 'react';
import { getRiskStatus, toggleKillSwitch, resumeCircuitBreaker } from '../services/api';
import { formatPrice } from '../hooks/useTrading';
import { useAuth } from '../context/AuthContext';

export default function RiskPanel({ addToast }) {
  const { user } = useAuth();
  const [riskData, setRiskData] = useState(null);
  const [updating, setUpdating] = useState(false);

  const isRiskAuthorized = user && (user.role === 'RISK_OFFICER' || user.role === 'ADMIN');

  const fetchRiskStatus = async () => {
    try {
      const data = await getRiskStatus();
      setRiskData(data);
    } catch (err) {
      console.error('Failed to fetch risk status', err);
    }
  };

  useEffect(() => {
    fetchRiskStatus();
    const interval = setInterval(fetchRiskStatus, 3000);
    return () => clearInterval(interval);
  }, []);

  const handleGlobalKillSwitch = async () => {
    if (!riskData) return;
    if (user && user.role === 'TRADER') {
      addToast?.('Clearance Denied: RISK_OFFICER or ADMIN role required to toggle emergency kill switches.', 'error', 4500);
      return;
    }

    const isCurrentlyActive = riskData.globalKillSwitchActive;
    const action = isCurrentlyActive ? 'DEACTIVATE' : 'ACTIVATE';
    setUpdating(true);
    try {
      await toggleKillSwitch({
        scope: 'GLOBAL',
        action,
        reason: isCurrentlyActive
          ? `Manual release by ${user ? user.fullName : 'Risk Operator'}`
          : `EMERGENCY HALT TRIGGERED BY ${user ? user.fullName : 'RISK DESK'}`
      });
      addToast?.(
        isCurrentlyActive ? 'Global Kill Switch DISARMED. Trading resumed.' : 'EMERGENCY GLOBAL KILL SWITCH ACTIVATED! All trading halted.',
        isCurrentlyActive ? 'info' : 'error'
      );
      fetchRiskStatus();
    } catch (err) {
      addToast?.(err.message, 'error');
    } finally {
      setUpdating(false);
    }
  };

  const handleSymbolKillSwitch = async (symbol) => {
    const isKilled = riskData?.symbolKillSwitches?.[symbol];
    const action = isKilled ? 'DEACTIVATE' : 'ACTIVATE';
    setUpdating(true);
    try {
      await toggleKillSwitch({
        scope: 'SYMBOL',
        symbol,
        action,
        reason: 'Symbol halt toggle'
      });
      addToast?.(
        isKilled ? `${symbol} trading halt removed` : `${symbol} HALTED via Symbol Kill Switch`,
        isKilled ? 'info' : 'warning'
      );
      fetchRiskStatus();
    } catch (err) {
      addToast?.(err.message, 'error');
    } finally {
      setUpdating(false);
    }
  };

  const handleResumeBreaker = async (symbol) => {
    setUpdating(true);
    try {
      await resumeCircuitBreaker(symbol);
      addToast?.(`Circuit breaker on ${symbol} manually resumed`, 'success');
      fetchRiskStatus();
    } catch (err) {
      addToast?.(err.message, 'error');
    } finally {
      setUpdating(false);
    }
  };

  const params = riskData?.parameters || {};
  const isGlobalKilled = !!riskData?.globalKillSwitchActive;
  const circuitHalts = riskData?.activeCircuitBreakers || {};
  const circuitHaltSymbols = Object.keys(circuitHalts);

  return (
    <div className="panel" style={{ height: '100%' }}>
      <div className="panel-header">
        <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
          <span className="panel-title">Risk Engine & Guardrail Sentinel</span>
          <span
            className="panel-badge"
            style={{
              background: isGlobalKilled ? 'var(--bear-bg)' : 'var(--bull-bg)',
              color: isGlobalKilled ? 'var(--bear)' : 'var(--bull)',
              border: `1px solid ${isGlobalKilled ? 'var(--bear)' : 'var(--bull)'}`
            }}
          >
            {isGlobalKilled ? 'HALTED' : 'ALL SYSTEMS NOMINAL'}
          </span>
        </div>

        <button
          className={`kill-switch-btn ${isGlobalKilled ? 'active-kill' : ''}`}
          onClick={handleGlobalKillSwitch}
          disabled={updating}
        >
          {isGlobalKilled ? '🛑 DISARM GLOBAL KILL SWITCH' : '⚠️ TRIGGER GLOBAL KILL SWITCH'}
        </button>
      </div>

      {/* Institutional Operator Clearance Alert */}
      <div className={`risk-clearance-bar ${isRiskAuthorized ? 'authorized' : 'restricted'}`}>
        <span className="clearance-icon">{isRiskAuthorized ? '🛡️' : '👁️'}</span>
        <div className="clearance-text">
          {isRiskAuthorized ? (
            <span>
              <strong>CLEARANCE VERIFIED:</strong> {user?.fullName} ({user?.role?.replace('_', ' ')}) &bull; Emergency Kill-Switch &amp; Circuit Breaker Override Permitted
            </span>
          ) : user ? (
            <span>
              <strong>READ-ONLY AUDIT:</strong> {user?.fullName} ({user?.role}) &bull; Ticker and parameter modification requires Risk Officer or Admin clearance.
            </span>
          ) : (
            <span>
              <strong>UNAUTHENTICATED AUDIT MODE:</strong> Real-time risk telemetry live. Sign in as Risk Officer for execution clearance.
            </span>
          )}
        </div>
      </div>

      <div className="panel-body" style={{ display: 'grid', gridTemplateColumns: '1.2fr 1fr', gap: '16px' }}>
        {/* Left: Active Guardrails & Halts */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
          {/* Circuit Breakers Alert Box */}
          <div
            style={{
              padding: '12px',
              borderRadius: 'var(--radius-sm)',
              background: circuitHaltSymbols.length > 0 ? 'var(--bear-bg)' : 'var(--bg-elevated)',
              border: `1px solid ${circuitHaltSymbols.length > 0 ? 'var(--bear)' : 'var(--border)'}`,
            }}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '6px' }}>
              <span style={{ fontSize: '11px', fontWeight: 700, color: circuitHaltSymbols.length > 0 ? 'var(--bear)' : 'var(--text-muted)' }}>
                CIRCUIT BREAKER VOLATILITY HALTS
              </span>
              <span className="mono" style={{ fontSize: '10px', color: 'var(--text-secondary)' }}>
                {circuitHaltSymbols.length} Active
              </span>
            </div>

            {circuitHaltSymbols.length === 0 ? (
              <div style={{ fontSize: '11px', color: 'var(--text-secondary)' }}>
                ✓ No symbols tripped volatility thresholds (Threshold: {params.circuitBreakerThresholdPercent || 10}% in 60s window).
              </div>
            ) : (
              <div style={{ display: 'flex', flexDirection: 'column', gap: '6px', marginTop: '6px' }}>
                {circuitHaltSymbols.map(sym => (
                  <div
                    key={sym}
                    style={{
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'space-between',
                      padding: '4px 8px',
                      background: 'var(--bg-base)',
                      borderRadius: '4px',
                      fontSize: '11px'
                    }}
                  >
                    <span style={{ fontWeight: 700, color: 'var(--bear)' }}>{sym} (TRIPPED)</span>
                    <button
                      className="symbol-chip"
                      style={{ fontSize: '10px', padding: '2px 8px', background: 'var(--bull-bg)', color: 'var(--bull)' }}
                      onClick={() => handleResumeBreaker(sym)}
                    >
                      Resume Symbol
                    </button>
                  </div>
                ))}
              </div>
            )}
          </div>

          {/* Symbol Specific Kill Switch Controls */}
          <div style={{ padding: '12px', background: 'var(--bg-elevated)', borderRadius: 'var(--radius-sm)', border: '1px solid var(--border)' }}>
            <div style={{ fontSize: '11px', fontWeight: 700, color: 'var(--text-muted)', marginBottom: '8px' }}>
              SYMBOL KILL SWITCH ISOLATION
            </div>
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: '8px' }}>
              {['AAPL', 'TSLA', 'MSFT', 'GOOGL', 'AMZN'].map(sym => {
                const isKilled = riskData?.symbolKillSwitches?.[sym];
                return (
                  <button
                    key={sym}
                    className="symbol-chip"
                    style={{
                      background: isKilled ? 'var(--bear-bg)' : 'transparent',
                      color: isKilled ? 'var(--bear)' : 'var(--text-primary)',
                      border: `1px solid ${isKilled ? 'var(--bear)' : 'var(--border)'}`,
                      fontSize: '11px'
                    }}
                    onClick={() => handleSymbolKillSwitch(sym)}
                  >
                    {sym} {isKilled ? '⛔ HALTED' : '✓ LIVE'}
                  </button>
                );
              })}
            </div>
          </div>
        </div>

        {/* Right: Risk Parameters Grid */}
        <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
          <div className="form-label">Active Pre-Trade Guardrail Limits</div>
          <div className="risk-grid">
            <div className="risk-card">
              <div className="risk-label">Fat-Finger Max Qty</div>
              <div className="risk-value">{params.maxOrderQuantity?.toLocaleString() || '10,000'} shares</div>
            </div>

            <div className="risk-card">
              <div className="risk-label">Max Order Notional</div>
              <div className="risk-value">${params.maxOrderNotional ? formatPrice(params.maxOrderNotional) : '500,000'}</div>
            </div>

            <div className="risk-card">
              <div className="risk-label">Price Collar Collar</div>
              <div className="risk-value">±{params.priceCollarPercent || 5.0}%</div>
            </div>

            <div className="risk-card">
              <div className="risk-label">Rate Limiter Limit</div>
              <div className="risk-value">{params.maxOrdersPerSecond || 50} orders / sec</div>
            </div>

            <div className="risk-card">
              <div className="risk-label">AI Gating Confidence</div>
              <div className="risk-value">{(params.aiMinConfidence || 0.65) * 100}% min</div>
            </div>

            <div className="risk-card">
              <div className="risk-label">AI Daily Notional Cap</div>
              <div className="risk-value">${params.aiMaxDailyNotional ? formatPrice(params.aiMaxDailyNotional) : '250,000'}</div>
            </div>

            <div className="risk-card">
              <div className="risk-label">Short-Selling Guardrail</div>
              <div className="risk-value" style={{ color: params.shortSellingAllowed ? 'var(--bear)' : 'var(--bull)' }}>
                {params.shortSellingAllowed ? '⚠️ PERMITTED' : '🛡️ ENFORCED (PROHIBITED)'}
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
