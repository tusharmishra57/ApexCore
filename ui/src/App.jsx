import { useState, useEffect, useCallback } from 'react';
import Topbar from './components/Topbar';
import TradingDeskPage from './pages/TradingDeskPage';
import AiForecastPage from './pages/AiForecastPage';
import RiskAuditPage from './pages/RiskAuditPage';
import LedgerModal from './components/LedgerModal';
import LoginModal from './components/LoginModal';
import { useAuth } from './context/AuthContext';
import { useToasts } from './hooks/useTrading';
import { getHealth, getActiveSymbols, getOrderBook, getRecentTrades } from './services/api';
import * as ws from './services/websocket';

export default function App() {
  const [activePage, setActivePage] = useState('stocks'); // 'stocks' | 'ai' | 'risk'
  const [activeSymbol, setActiveSymbol] = useState('AAPL');
  const [symbols, setSymbols] = useState(['AAPL', 'TSLA', 'MSFT', 'GOOGL', 'AMZN']);
  const [engineHealth, setEngineHealth] = useState(true);
  const [wsConnected, setWsConnected] = useState(false);
  const [orderBook, setOrderBook] = useState(null);
  const [trades, setTrades] = useState([]);
  const [selectedTradeForLedger, setSelectedTradeForLedger] = useState(null);

  const { toasts, addToast, removeToast } = useToasts();
  const { isLoginModalOpen, openLoginModal, closeLoginModal } = useAuth();

  // 1. Initial Data Fetch & Polling
  const refreshEngineData = useCallback(async () => {
    try {
      const [healthRes, symbolsRes, bookRes, tradesRes] = await Promise.allSettled([
        getHealth(),
        getActiveSymbols(),
        getOrderBook(activeSymbol),
        getRecentTrades(100),
      ]);

      if (healthRes.status === 'fulfilled') {
        setEngineHealth(healthRes.value?.status === 'UP');
      } else {
        setEngineHealth(false);
      }

      if (symbolsRes.status === 'fulfilled' && symbolsRes.value?.length > 0) {
        setSymbols(Array.from(new Set([...symbolsRes.value, 'AAPL', 'TSLA', 'MSFT', 'GOOGL', 'AMZN'])));
      }

      if (bookRes.status === 'fulfilled') {
        setOrderBook(bookRes.value);
      }

      if (tradesRes.status === 'fulfilled' && tradesRes.value) {
        setTrades(prev => {
          const tradeMap = new Map();
          (tradesRes.value || []).forEach(t => tradeMap.set(t.tradeId, t));
          prev.forEach(t => tradeMap.set(t.tradeId, t));
          return Array.from(tradeMap.values()).sort((a, b) => new Date(b.timestamp) - new Date(a.timestamp));
        });
      }
    } catch (err) {
      console.warn('Background sync error', err);
    }
  }, [activeSymbol]);

  useEffect(() => {
    refreshEngineData();
    const interval = setInterval(refreshEngineData, 2500);
    return () => clearInterval(interval);
  }, [refreshEngineData]);

  // 2. Real-time WebSocket connection
  useEffect(() => {
    ws.onConnect(() => {
      setWsConnected(true);
      addToast('Real-time STOMP WebSocket connected', 'info', 2500);

      ws.subscribe('/topic/trades', (newTrade) => {
        setTrades(prev => [newTrade, ...prev.filter(t => t.tradeId !== newTrade.tradeId)].slice(0, 300));
        if (newTrade.symbol === activeSymbol) {
          getOrderBook(activeSymbol).then(setOrderBook).catch(() => {});
        }
      });
    });

    ws.onDisconnect(() => setWsConnected(false));
    ws.onError(() => setWsConnected(false));
    ws.connect();

    return () => {
      ws.disconnect();
    };
  }, [activeSymbol, addToast]);

  const handleOrderSubmitted = (order) => {
    setTimeout(() => {
      getOrderBook(activeSymbol).then(setOrderBook).catch(() => {});
      getRecentTrades(100).then(res => {
        if (res) setTrades(res);
      }).catch(() => {});
    }, 150);
  };

  return (
    <div className="app-container">
      {/* Top Header with Multi-Page Navigation and User Profile */}
      <Topbar
        activePage={activePage}
        onPageChange={setActivePage}
        wsConnected={wsConnected}
        engineHealth={engineHealth}
        symbols={symbols}
        activeSymbol={activeSymbol}
        onSymbolChange={(sym) => {
          setActiveSymbol(sym);
          getOrderBook(sym).then(setOrderBook).catch(() => {});
        }}
        onOpenLogin={openLoginModal}
      />

      {/* Main Page Content */}
      <main className="app-main-viewport">
        {activePage === 'stocks' && (
          <TradingDeskPage
            activeSymbol={activeSymbol}
            orderBook={orderBook}
            trades={trades}
            onOrderSubmitted={handleOrderSubmitted}
            onSelectTrade={setSelectedTradeForLedger}
            addToast={addToast}
            onOpenLogin={openLoginModal}
          />
        )}

        {activePage === 'ai' && (
          <AiForecastPage
            activeSymbol={activeSymbol}
            onSymbolChange={setActiveSymbol}
            addToast={addToast}
            onOrderSubmitted={handleOrderSubmitted}
            onOpenLogin={openLoginModal}
          />
        )}

        {activePage === 'risk' && (
          <RiskAuditPage
            activeSymbol={activeSymbol}
            addToast={addToast}
            onSelectTrade={setSelectedTradeForLedger}
            onOpenLogin={openLoginModal}
          />
        )}
      </main>

      {/* ACID Double-Entry Ledger Modal */}
      {selectedTradeForLedger && (
        <LedgerModal
          trade={selectedTradeForLedger}
          onClose={() => setSelectedTradeForLedger(null)}
        />
      )}

      {/* Institutional User Login / Registration Modal */}
      <LoginModal
        isOpen={isLoginModalOpen}
        onClose={closeLoginModal}
        addToast={addToast}
      />

      {/* Floating Toast Alerts */}
      <div className="toast-container">
        {toasts.map(toast => (
          <div
            key={toast.id}
            className={`toast ${toast.type}`}
            onClick={() => removeToast(toast.id)}
          >
            {toast.message}
          </div>
        ))}
      </div>
    </div>
  );
}
