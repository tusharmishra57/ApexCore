import { useState, useEffect } from 'react';
import { getLedgerByTrade } from '../services/api';
import { formatPrice, formatQty, formatTime, shortId } from '../hooks/useTrading';

export default function LedgerModal({ trade, onClose }) {
  const [entries, setEntries] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  useEffect(() => {
    if (!trade?.tradeId) return;
    setLoading(true);
    setError(null);
    getLedgerByTrade(trade.tradeId)
      .then(res => setEntries(res || []))
      .catch(err => setError(err.message))
      .finally(() => setLoading(false));
  }, [trade?.tradeId]);

  if (!trade) return null;

  // Verify double-entry balance: sum of debits should equal sum of credits for cash and stock
  const cashDebits = entries.filter(e => e.entryType === 'DEBIT' && e.assetClass === 'CASH').reduce((sum, e) => sum + parseFloat(e.amount), 0);
  const cashCredits = entries.filter(e => e.entryType === 'CREDIT' && e.assetClass === 'CASH').reduce((sum, e) => sum + parseFloat(e.amount), 0);
  const stockDebits = entries.filter(e => e.entryType === 'DEBIT' && e.assetClass === 'STOCK').reduce((sum, e) => sum + parseFloat(e.amount), 0);
  const stockCredits = entries.filter(e => e.entryType === 'CREDIT' && e.assetClass === 'STOCK').reduce((sum, e) => sum + parseFloat(e.amount), 0);

  const isBalanced = entries.length === 4 &&
    Math.abs(cashDebits - cashCredits) < 0.0001 &&
    Math.abs(stockDebits - stockCredits) < 0.0001;

  return (
    <div
      style={{
        position: 'fixed',
        top: 0,
        left: 0,
        right: 0,
        bottom: 0,
        background: 'rgba(0, 0, 0, 0.75)',
        backdropFilter: 'blur(8px)',
        zIndex: 1000,
        display: 'flex',
        alignItems: 'center',
        justifyContent: 'center',
        padding: '20px'
      }}
      onClick={onClose}
    >
      <div
        className="panel"
        style={{
          width: '780px',
          maxWidth: '95vw',
          maxHeight: '85vh',
          borderRadius: 'var(--radius-lg)',
          boxShadow: '0 20px 50px rgba(0, 0, 0, 0.7), 0 0 40px rgba(99, 102, 241, 0.2)',
          border: '1px solid var(--border-accent)',
          animation: 'slide-up 0.3s var(--ease-out)',
        }}
        onClick={e => e.stopPropagation()}
      >
        <div className="panel-header" style={{ padding: '16px 20px' }}>
          <div style={{ display: 'flex', alignItems: 'center', gap: '10px' }}>
            <span style={{ fontSize: '18px' }}>⚖️</span>
            <div>
              <div style={{ fontWeight: 700, fontSize: '14px', color: 'var(--text-primary)' }}>
                ACID Double-Entry Ledger Audit
              </div>
              <div style={{ fontSize: '11px', color: 'var(--text-muted)', fontFamily: 'var(--font-mono)' }}>
                Trade ID: {trade.tradeId}
              </div>
            </div>
          </div>
          <button
            onClick={onClose}
            style={{
              background: 'transparent',
              border: 'none',
              color: 'var(--text-muted)',
              fontSize: '20px',
              cursor: 'pointer',
              padding: '4px'
            }}
          >
            ✕
          </button>
        </div>

        <div className="panel-body" style={{ padding: '20px', display: 'flex', flexDirection: 'column', gap: '16px' }}>
          {/* Audit Verification Banner */}
          <div
            style={{
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'space-between',
              padding: '12px 16px',
              borderRadius: 'var(--radius-sm)',
              background: isBalanced ? 'var(--bull-bg)' : 'var(--bg-elevated)',
              border: `1px solid ${isBalanced ? 'var(--bull)' : 'var(--border)'}`
            }}
          >
            <div style={{ display: 'flex', alignItems: 'center', gap: '8px' }}>
              <span style={{ fontSize: '16px' }}>{isBalanced ? '✅' : '⏳'}</span>
              <span style={{ fontSize: '12px', fontWeight: 600, color: isBalanced ? 'var(--bull)' : 'var(--text-primary)' }}>
                {isBalanced
                  ? 'Double-Entry Invariant Satisfied: Sum(Debit) ≡ Sum(Credit) across all legs'
                  : 'Ledger Audit State: ' + (loading ? 'Loading...' : (error ? 'Fetch error' : 'Verifying entries'))}
              </span>
            </div>
            <span
              style={{
                fontSize: '10px',
                fontFamily: 'var(--font-mono)',
                padding: '2px 8px',
                borderRadius: '4px',
                background: 'rgba(99, 102, 241, 0.2)',
                color: 'var(--accent-light)'
              }}
            >
              PostgreSQL Append-Only
            </span>
          </div>

          {/* Trade Execution Metadata */}
          <div
            style={{
              display: 'grid',
              gridTemplateColumns: 'repeat(4, 1fr)',
              gap: '10px',
              padding: '12px',
              background: 'var(--bg-base)',
              borderRadius: 'var(--radius-sm)',
              fontFamily: 'var(--font-mono)',
              fontSize: '11px'
            }}
          >
            <div>
              <div style={{ color: 'var(--text-muted)', fontSize: '10px' }}>SYMBOL</div>
              <div style={{ fontWeight: 700, color: 'var(--text-primary)' }}>{trade.symbol}</div>
            </div>
            <div>
              <div style={{ color: 'var(--text-muted)', fontSize: '10px' }}>PRICE</div>
              <div style={{ fontWeight: 700, color: 'var(--bull)' }}>${formatPrice(trade.price)}</div>
            </div>
            <div>
              <div style={{ color: 'var(--text-muted)', fontSize: '10px' }}>QUANTITY</div>
              <div style={{ fontWeight: 700 }}>{formatQty(trade.quantity || trade.qty)}</div>
            </div>
            <div>
              <div style={{ color: 'var(--text-muted)', fontSize: '10px' }}>TOTAL NOTIONAL</div>
              <div style={{ fontWeight: 700, color: 'var(--accent-light)' }}>
                ${formatPrice((parseFloat(trade.price) || 0) * (parseFloat(trade.quantity || trade.qty) || 0))}
              </div>
            </div>
          </div>

          {/* Ledger Table */}
          <div style={{ overflowX: 'auto' }}>
            <table className="ledger-table">
              <thead>
                <tr>
                  <th>Entry Type</th>
                  <th>Asset</th>
                  <th>Order ID</th>
                  <th>Amount</th>
                  <th>Price</th>
                  <th>WAL Seq</th>
                  <th>Timestamp</th>
                </tr>
              </thead>
              <tbody>
                {loading ? (
                  <tr>
                    <td colSpan="7" style={{ textAlign: 'center', padding: '20px', color: 'var(--text-muted)' }}>
                      Querying Neon PostgreSQL ledger...
                    </td>
                  </tr>
                ) : error ? (
                  <tr>
                    <td colSpan="7" style={{ textAlign: 'center', padding: '20px', color: 'var(--bear)' }}>
                      {error}
                    </td>
                  </tr>
                ) : entries.length === 0 ? (
                  <tr>
                    <td colSpan="7" style={{ textAlign: 'center', padding: '20px', color: 'var(--text-muted)' }}>
                      No ledger entries found for trade. (Simulated or pending flush)
                    </td>
                  </tr>
                ) : (
                  entries.map((entry, idx) => {
                    const isDebit = entry.entryType === 'DEBIT';
                    return (
                      <tr key={entry.id || idx}>
                        <td className={isDebit ? 'debit' : 'credit'} style={{ fontWeight: 700 }}>
                          {entry.entryType}
                        </td>
                        <td>
                          <span
                            style={{
                              padding: '2px 6px',
                              borderRadius: '3px',
                              fontSize: '10px',
                              fontWeight: 600,
                              background: entry.assetClass === 'CASH' ? 'rgba(56, 189, 248, 0.15)' : 'rgba(168, 85, 247, 0.15)',
                              color: entry.assetClass === 'CASH' ? 'var(--info)' : '#c084fc'
                            }}
                          >
                            {entry.assetClass} ({entry.symbol})
                          </span>
                        </td>
                        <td title={entry.orderId}>{shortId(entry.orderId)}</td>
                        <td style={{ fontWeight: 600 }}>
                          {entry.assetClass === 'CASH' ? `$${formatPrice(entry.amount)}` : `${formatQty(entry.amount)} shs`}
                        </td>
                        <td>${formatPrice(entry.price)}</td>
                        <td>#{entry.walSequenceId}</td>
                        <td style={{ color: 'var(--text-muted)', fontSize: '10px' }}>
                          {formatTime(entry.timestamp)}
                        </td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>

          <div
            style={{
              fontSize: '11px',
              color: 'var(--text-muted)',
              lineHeight: 1.4,
              borderTop: '1px solid var(--border)',
              paddingTop: '12px'
            }}
          >
            <strong>ACID Guarantee:</strong> All entries are strictly append-only (UPDATE and DELETE statements are banned at both JPA and Database Trigger levels). The double-entry invariant is verified prior to transaction commit.
          </div>
        </div>
      </div>
    </div>
  );
}
