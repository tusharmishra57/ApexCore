import { useState, useEffect } from 'react';
import RiskPanel from '../components/RiskPanel';
import { getRecentTrades, getLedgerByTrade } from '../services/api';
import { formatPrice, formatQty, formatTime, shortId } from '../hooks/useTrading';

export default function RiskAuditPage({ activeSymbol, addToast, onSelectTrade }) {
  const [recentTrades, setRecentTrades] = useState([]);
  const [selectedTrade, setSelectedTrade] = useState(null);
  const [ledgerEntries, setLedgerEntries] = useState([]);
  const [loadingLedger, setLoadingLedger] = useState(false);

  useEffect(() => {
    getRecentTrades(30)
      .then(trades => {
        setRecentTrades(trades || []);
        if (trades?.length > 0) {
          handleInspectTrade(trades[0]);
        }
      })
      .catch(() => {});
  }, []);

  const handleInspectTrade = (trade) => {
    setSelectedTrade(trade);
    if (!trade?.tradeId) return;
    setLoadingLedger(true);
    getLedgerByTrade(trade.tradeId)
      .then(entries => setLedgerEntries(entries || []))
      .catch(() => setLedgerEntries([]))
      .finally(() => setLoadingLedger(false));
  };

  return (
    <div className="risk-audit-page">
      {/* Top Half: Risk Sentinel & Circuit Breakers */}
      <div className="risk-top-section">
        <RiskPanel addToast={addToast} activeSymbol={activeSymbol} />
      </div>

      {/* Bottom Half: ACID Double-Entry Ledger Inspector */}
      <div className="ledger-bottom-section panel">
        <div className="panel-header">
          <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
            <span className="panel-title">Neon PostgreSQL ACID Double-Entry Ledger Audit</span>
            <span className="panel-badge" style={{ background: 'rgba(34, 197, 94, 0.15)', color: 'var(--bull)' }}>
              Append-Only (No UPDATE / DELETE)
            </span>
          </div>

          {selectedTrade && (
            <span className="mono" style={{ fontSize: '11px', color: 'var(--text-secondary)' }}>
              Inspecting Trade: <strong>{shortId(selectedTrade.tradeId)}</strong> ({selectedTrade.symbol} @ ${formatPrice(selectedTrade.price)})
            </span>
          )}
        </div>

        <div className="panel-body" style={{ display: 'grid', gridTemplateColumns: '320px 1fr', gap: '16px' }}>
          {/* Recent Trades to Select */}
          <div className="ledger-trades-picker">
            <div className="form-label" style={{ marginBottom: '8px' }}>EXECUTED TRADES (SELECT TO AUDIT)</div>
            <div className="ledger-trades-list">
              {recentTrades.length === 0 ? (
                <div className="empty-state" style={{ padding: '20px' }}>
                  <div className="empty-state-text">No executions logged yet</div>
                </div>
              ) : (
                recentTrades.map((t, idx) => {
                  const isSelected = selectedTrade?.tradeId === t.tradeId;
                  return (
                    <div
                      key={t.tradeId || idx}
                      className={`ledger-trade-item ${isSelected ? 'selected' : ''}`}
                      onClick={() => handleInspectTrade(t)}
                    >
                      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                        <span className="mono" style={{ fontWeight: 700 }}>{t.symbol}</span>
                        <span className="mono" style={{ color: 'var(--bull)', fontWeight: 600 }}>${formatPrice(t.price)}</span>
                      </div>
                      <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: '10px', color: 'var(--text-muted)' }}>
                        <span>Qty: {formatQty(t.quantity || t.qty)}</span>
                        <span>{formatTime(t.timestamp)}</span>
                      </div>
                    </div>
                  );
                })
              )}
            </div>
          </div>

          {/* Double-Entry 4-Leg Breakdown */}
          <div className="ledger-legs-viewer">
            <div className="form-label" style={{ marginBottom: '8px' }}>
              4-LEG DOUBLE-ENTRY JOURNAL RECORDS (DEBIT ≡ CREDIT)
            </div>

            <div style={{ overflowX: 'auto' }}>
              <table className="ledger-table">
                <thead>
                  <tr>
                    <th>Type</th>
                    <th>Asset Class</th>
                    <th>Order ID</th>
                    <th>Amount</th>
                    <th>Price</th>
                    <th>WAL Seq</th>
                    <th>Timestamp</th>
                  </tr>
                </thead>
                <tbody>
                  {loadingLedger ? (
                    <tr>
                      <td colSpan="7" style={{ textAlign: 'center', padding: '24px', color: 'var(--text-muted)' }}>
                        Querying PostgreSQL double-entry audit records…
                      </td>
                    </tr>
                  ) : ledgerEntries.length === 0 ? (
                    <tr>
                      <td colSpan="7" style={{ textAlign: 'center', padding: '24px', color: 'var(--text-muted)' }}>
                        Select a trade on the left or place an order to audit its 4-leg ledger journal.
                      </td>
                    </tr>
                  ) : (
                    ledgerEntries.map((e, idx) => {
                      const isDebit = e.entryType === 'DEBIT';
                      return (
                        <tr key={e.id || idx}>
                          <td className={isDebit ? 'debit' : 'credit'} style={{ fontWeight: 700 }}>
                            {e.entryType}
                          </td>
                          <td>
                            <span
                              style={{
                                padding: '2px 6px',
                                borderRadius: '3px',
                                fontSize: '10px',
                                fontWeight: 600,
                                background: e.assetClass === 'CASH' ? 'rgba(56, 189, 248, 0.15)' : 'rgba(168, 85, 247, 0.15)',
                                color: e.assetClass === 'CASH' ? 'var(--info)' : '#c084fc',
                              }}
                            >
                              {e.assetClass} ({e.symbol})
                            </span>
                          </td>
                          <td className="mono">{shortId(e.orderId)}</td>
                          <td className="mono" style={{ fontWeight: 600 }}>
                            {e.assetClass === 'CASH' ? `$${formatPrice(e.amount)}` : `${formatQty(e.amount)} shs`}
                          </td>
                          <td className="mono">${formatPrice(e.price)}</td>
                          <td className="mono">#{e.walSequenceId}</td>
                          <td style={{ color: 'var(--text-muted)', fontSize: '10px' }}>
                            {formatTime(e.timestamp)}
                          </td>
                        </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            </div>

            <div className="ledger-audit-note">
              🛡️ <strong>PostgreSQL Invariant Verification:</strong> Every trade creates exactly 2 DEBIT and 2 CREDIT legs across buyer &amp; seller cash and stock accounts. Database triggers and Hibernate JPA prevent any UPDATE or DELETE operations.
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
