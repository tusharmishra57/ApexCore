import { useState, useEffect, useRef } from 'react';
import { useAuth } from '../context/AuthContext';

export default function Topbar({
  activePage,
  onPageChange,
  wsConnected,
  engineHealth,
  symbols,
  activeSymbol,
  onSymbolChange,
  onOpenLogin,
}) {
  const [clock, setClock] = useState(() => new Date());
  const [isProfileMenuOpen, setIsProfileMenuOpen] = useState(false);
  const profileMenuRef = useRef(null);

  const { user, isAuthenticated, logout } = useAuth();

  useEffect(() => {
    const id = setInterval(() => setClock(new Date()), 1000);
    return () => clearInterval(id);
  }, []);

  // Close profile dropdown when clicking outside
  useEffect(() => {
    const handleClickOutside = (e) => {
      if (profileMenuRef.current && !profileMenuRef.current.contains(e.target)) {
        setIsProfileMenuOpen(false);
      }
    };
    document.addEventListener('mousedown', handleClickOutside);
    return () => document.removeEventListener('mousedown', handleClickOutside);
  }, []);

  const getInitials = (name) => {
    if (!name) return 'TR';
    return name
      .split(' ')
      .map((n) => n[0])
      .join('')
      .toUpperCase()
      .slice(0, 2);
  };

  const formatCurrency = (amount) => {
    if (amount == null) return '$0.00';
    const num = Number(amount);
    if (num >= 1_000_000) {
      return `$${(num / 1_000_000).toFixed(2)}M`;
    }
    return `$${num.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
  };

  return (
    <header className="topbar">
      {/* Brand */}
      <div className="topbar-brand">
        <div className="topbar-logo">A</div>
        <div className="brand-text-col">
          <div className="topbar-title">ApexCore</div>
          <div className="topbar-subtitle">INSTITUTIONAL DESK</div>
        </div>
      </div>

      {/* Main Page Navigation Tabs */}
      <nav className="topbar-nav-tabs">
        <button
          className={`nav-tab-btn ${activePage === 'stocks' ? 'active' : ''}`}
          onClick={() => onPageChange('stocks')}
        >
          <span className="tab-icon">📊</span>
          <span className="tab-title">Trading Terminal</span>
        </button>

        <button
          className={`nav-tab-btn ${activePage === 'ai' ? 'active' : ''}`}
          onClick={() => onPageChange('ai')}
        >
          <span className="tab-icon">🧠</span>
          <span className="tab-title">AI Forecasting</span>
          <span className="nav-badge-ai">NLP</span>
        </button>

        <button
          className={`nav-tab-btn ${activePage === 'risk' ? 'active' : ''}`}
          onClick={() => onPageChange('risk')}
        >
          <span className="tab-icon">🛡️</span>
          <span className="tab-title">Risk &amp; Audit</span>
        </button>
      </nav>

      {/* Symbol Chips (Fast Switcher) */}
      <div className="topbar-ticker-switcher">
        {(symbols || ['AAPL', 'TSLA', 'MSFT', 'GOOGL', 'AMZN']).map((sym) => (
          <button
            key={sym}
            className={`symbol-chip ${activeSymbol === sym ? 'active' : ''}`}
            onClick={() => onSymbolChange(sym)}
          >
            {sym}
          </button>
        ))}
      </div>

      {/* System Telemetry & Status */}
      <div className="topbar-status">
        <div className="status-indicator">
          <span className={`status-dot ${wsConnected ? 'online' : 'offline'}`} />
          <span className="status-label">{wsConnected ? 'STOMP Live' : 'WS Offline'}</span>
        </div>

        <div className="status-indicator">
          <span className={`status-dot ${engineHealth ? 'online' : 'offline'}`} />
          <span className="status-label">{engineHealth ? 'Engine OK' : 'Engine Down'}</span>
        </div>

        <div className="topbar-clock mono">
          {clock.toLocaleTimeString('en-US', { hour12: false })}
        </div>
      </div>

      {/* Institutional User Profile / Login Area */}
      <div className="topbar-user-area" ref={profileMenuRef}>
        {isAuthenticated && user ? (
          <div className="user-profile-widget">
            <button
              type="button"
              className="user-profile-btn"
              onClick={() => setIsProfileMenuOpen(!isProfileMenuOpen)}
              aria-expanded={isProfileMenuOpen}
              aria-label="User account menu"
            >
              <div className="user-avatar-badge">
                {getInitials(user.fullName)}
                <span className="user-online-pip" />
              </div>

              <div className="user-meta-col">
                <div className="user-fullname-row">
                  <span className="user-fullname">{user.fullName}</span>
                  <span className={`user-role-badge role-${user.role.toLowerCase()}`}>
                    {user.role.replace('_', ' ')}
                  </span>
                </div>
                <div className="user-buying-power mono">
                  <span className="power-label">PWR:</span>{' '}
                  <span className="power-val">{formatCurrency(user.buyingPower)}</span>
                </div>
              </div>

              <span className="user-caret">▾</span>
            </button>

            {/* User Dropdown Menu */}
            {isProfileMenuOpen && (
              <div className="user-dropdown-menu">
                <div className="dropdown-header">
                  <div className="dropdown-user-title">{user.fullName}</div>
                  <div className="dropdown-user-handle mono">@{user.username}</div>
                  <div className="dropdown-desk-tag">{user.desk || 'EQUITIES_QUANT'} DESK</div>
                </div>

                <div className="dropdown-stats-grid">
                  <div className="stat-box">
                    <span className="stat-label">Role Clearance</span>
                    <span className={`stat-val-role role-${user.role.toLowerCase()}`}>
                      {user.role.replace('_', ' ')}
                    </span>
                  </div>
                  <div className="stat-box">
                    <span className="stat-label">Buying Power</span>
                    <span className="stat-val mono">{formatCurrency(user.buyingPower)}</span>
                  </div>
                </div>

                <div className="dropdown-divider" />

                <button
                  type="button"
                  className="dropdown-menu-item"
                  onClick={() => {
                    setIsProfileMenuOpen(false);
                    onOpenLogin();
                  }}
                >
                  <span className="menu-icon">🔄</span> Switch Account / Persona
                </button>

                <button
                  type="button"
                  className="dropdown-menu-item logout-item"
                  onClick={() => {
                    setIsProfileMenuOpen(false);
                    logout();
                  }}
                >
                  <span className="menu-icon">🚪</span> Sign Out of Terminal
                </button>
              </div>
            )}
          </div>
        ) : (
          <button
            type="button"
            className="topbar-login-btn"
            onClick={onOpenLogin}
          >
            <span className="login-btn-icon">🔐</span>
            <span>Sign In</span>
          </button>
        )}
      </div>
    </header>
  );
}
