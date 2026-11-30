import { useState, useEffect, useRef } from 'react';
import { useAuth } from '../context/AuthContext';

export default function LoginModal({ isOpen, onClose, addToast }) {
  const { login, register, demoAccounts } = useAuth();

  const [activeTab, setActiveTab] = useState('login'); // 'login' | 'register'
  const [usernameOrEmail, setUsernameOrEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);

  // Registration state
  const [regUsername, setRegUsername] = useState('');
  const [regEmail, setRegEmail] = useState('');
  const [regFullName, setRegFullName] = useState('');
  const [regPassword, setRegPassword] = useState('');
  const [regRole, setRegRole] = useState('TRADER');
  const [regDesk, setRegDesk] = useState('EQUITIES_QUANT');

  const [isLoading, setIsLoading] = useState(false);
  const [errorMessage, setErrorMessage] = useState('');

  const modalRef = useRef(null);
  const initialInputRef = useRef(null);

  // Focus input when opened
  useEffect(() => {
    if (isOpen) {
      const timer = setTimeout(() => {
        initialInputRef.current?.focus();
      }, 50);
      return () => clearTimeout(timer);
    }
  }, [isOpen, activeTab]);

  // Handle ESC key to close
  useEffect(() => {
    const handleKeyDown = (e) => {
      if (e.key === 'Escape' && isOpen) {
        onClose();
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [isOpen, onClose]);

  if (!isOpen) return null;

  const handleLoginSubmit = async (e) => {
    e.preventDefault();
    if (!usernameOrEmail.trim() || !password) {
      setErrorMessage('Please provide both username/email and password.');
      return;
    }

    setIsLoading(true);
    setErrorMessage('');

    try {
      const user = await login(usernameOrEmail.trim(), password);
      if (addToast) {
        addToast(`Welcome back, ${user.fullName} (${user.role})`, 'success', 3500);
      }
      onClose();
    } catch (err) {
      setErrorMessage(err.message || 'Authentication failed. Please check credentials.');
    } finally {
      setIsLoading(false);
    }
  };

  const handleRegisterSubmit = async (e) => {
    e.preventDefault();
    if (!regUsername.trim() || !regEmail.trim() || !regFullName.trim() || !regPassword) {
      setErrorMessage('Please fill in all required registration fields.');
      return;
    }
    if (regPassword.length < 6) {
      setErrorMessage('Password must be at least 6 characters long.');
      return;
    }

    setIsLoading(true);
    setErrorMessage('');

    try {
      const user = await register({
        username: regUsername.trim(),
        email: regEmail.trim(),
        fullName: regFullName.trim(),
        password: regPassword,
        role: regRole,
        desk: regDesk,
      });
      if (addToast) {
        addToast(`Account created! Welcome to ApexCore, ${user.fullName}`, 'success', 4000);
      }
      onClose();
    } catch (err) {
      setErrorMessage(err.message || 'Registration failed. Please try a different username or email.');
    } finally {
      setIsLoading(false);
    }
  };

  const handleQuickFill = (account) => {
    setActiveTab('login');
    setUsernameOrEmail(account.username);
    setPassword(account.password);
    setErrorMessage('');
  };

  const handleQuickLogin = async (account) => {
    setIsLoading(true);
    setErrorMessage('');
    try {
      const user = await login(account.username, account.password);
      if (addToast) {
        addToast(`Signed in as ${user.fullName} (${user.role})`, 'success', 3500);
      }
      onClose();
    } catch (err) {
      setErrorMessage(err.message || 'Quick login failed.');
    } finally {
      setIsLoading(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div
        className="modal-container login-modal-card"
        ref={modalRef}
        onClick={(e) => e.stopPropagation()}
        role="dialog"
        aria-modal="true"
        aria-labelledby="auth-modal-title"
      >
        {/* Header */}
        <div className="login-modal-header">
          <div className="login-header-branding">
            <div className="login-brand-icon">A</div>
            <div>
              <h2 id="auth-modal-title" className="login-title">ApexCore Gateway</h2>
              <div className="login-subtitle">SECURE INSTITUTIONAL AUTHENTICATION</div>
            </div>
          </div>
          <button
            type="button"
            className="modal-close-btn"
            onClick={onClose}
            aria-label="Close authentication modal"
          >
            ✕
          </button>
        </div>

        {/* Security Badge */}
        <div className="login-security-badge">
          <span className="security-icon">🔒</span>
          <span>256-Bit TLS &bull; Cryptographic HMAC Tokens &bull; Role-Enforced Trading Engine</span>
        </div>

        {/* Tab Switcher */}
        <div className="login-tab-bar">
          <button
            type="button"
            className={`login-tab-btn ${activeTab === 'login' ? 'active' : ''}`}
            onClick={() => {
              setActiveTab('login');
              setErrorMessage('');
            }}
          >
            Sign In
          </button>
          <button
            type="button"
            className={`login-tab-btn ${activeTab === 'register' ? 'active' : ''}`}
            onClick={() => {
              setActiveTab('register');
              setErrorMessage('');
            }}
          >
            Register Account
          </button>
        </div>

        {/* Error notification */}
        {errorMessage && (
          <div className="login-error-alert" role="alert">
            <span className="error-icon">⚠️</span>
            <span>{errorMessage}</span>
          </div>
        )}

        {/* Content Body */}
        {activeTab === 'login' ? (
          <div className="login-tab-content">
            {/* Quick Demo Accounts */}
            <div className="quick-login-section">
              <div className="quick-login-label">
                <span>⚡ 1-Click Institutional Demo Profiles:</span>
              </div>
              <div className="quick-login-chips">
                {(demoAccounts || []).map((acc) => (
                  <button
                    key={acc.username}
                    type="button"
                    className="quick-demo-btn"
                    onClick={() => handleQuickLogin(acc)}
                    disabled={isLoading}
                    title={`${acc.title} - ${acc.description}`}
                  >
                    <div className="demo-btn-top">
                      <span className="demo-btn-name">{acc.fullName}</span>
                      <span className={`demo-role-pill role-${acc.role.toLowerCase()}`}>
                        {acc.role.replace('_', ' ')}
                      </span>
                    </div>
                    <div className="demo-btn-bottom">
                      <span>{acc.title}</span>
                      <span className="demo-fill-link" onClick={(e) => { e.stopPropagation(); handleQuickFill(acc); }}>
                        Fill Form ↗
                      </span>
                    </div>
                  </button>
                ))}
              </div>
            </div>

            <div className="login-divider">
              <span>OR ENTER CREDENTIALS</span>
            </div>

            {/* Standard Sign In Form */}
            <form onSubmit={handleLoginSubmit} className="login-form">
              <div className="form-group">
                <label htmlFor="login-username" className="form-label">
                  Trader ID or Institutional Email
                </label>
                <input
                  id="login-username"
                  name="username"
                  ref={initialInputRef}
                  type="text"
                  autoComplete="username"
                  className="form-input"
                  placeholder="e.g. trader1 or sarah.chen@apex.institutional"
                  value={usernameOrEmail}
                  onChange={(e) => setUsernameOrEmail(e.target.value)}
                  required
                  disabled={isLoading}
                />
              </div>

              <div className="form-group">
                <div className="form-label-row">
                  <label htmlFor="login-password" className="form-label">
                    Password
                  </label>
                  <button
                    type="button"
                    className="password-toggle-link"
                    onClick={() => setShowPassword(!showPassword)}
                    tabIndex={-1}
                  >
                    {showPassword ? 'Hide password' : 'Show password'}
                  </button>
                </div>
                <div className="password-input-wrapper">
                  <input
                    id="login-password"
                    name="password"
                    type={showPassword ? 'text' : 'password'}
                    autoComplete="current-password"
                    className="form-input password-input"
                    placeholder="Enter password"
                    value={password}
                    onChange={(e) => setPassword(e.target.value)}
                    required
                    disabled={isLoading}
                  />
                </div>
              </div>

              <button
                type="submit"
                className="btn-primary login-submit-btn"
                disabled={isLoading}
              >
                {isLoading ? (
                  <span className="spinner-label">
                    <span className="auth-spinner" /> Authenticating...
                  </span>
                ) : (
                  'Sign In to Terminal'
                )}
              </button>
            </form>
          </div>
        ) : (
          /* Register Form */
          <form onSubmit={handleRegisterSubmit} className="login-form register-form">
            <div className="form-row-dual">
              <div className="form-group">
                <label htmlFor="reg-fullname" className="form-label">
                  Full Name
                </label>
                <input
                  id="reg-fullname"
                  name="name"
                  ref={initialInputRef}
                  type="text"
                  autoComplete="name"
                  className="form-input"
                  placeholder="e.g. Alex Morgan"
                  value={regFullName}
                  onChange={(e) => setRegFullName(e.target.value)}
                  required
                  disabled={isLoading}
                />
              </div>

              <div className="form-group">
                <label htmlFor="reg-username" className="form-label">
                  Trader Handle
                </label>
                <input
                  id="reg-username"
                  name="username"
                  type="text"
                  autoComplete="username"
                  className="form-input"
                  placeholder="e.g. amorgan_quant"
                  value={regUsername}
                  onChange={(e) => setRegUsername(e.target.value)}
                  required
                  disabled={isLoading}
                />
              </div>
            </div>

            <div className="form-group">
              <label htmlFor="reg-email" className="form-label">
                Institutional Email
              </label>
              <input
                id="reg-email"
                name="email"
                type="email"
                autoComplete="email"
                className="form-input"
                placeholder="e.g. amorgan@institution.com"
                value={regEmail}
                onChange={(e) => setRegEmail(e.target.value)}
                required
                disabled={isLoading}
              />
            </div>

            <div className="form-row-dual">
              <div className="form-group">
                <label htmlFor="reg-role" className="form-label">
                  Institutional Role
                </label>
                <select
                  id="reg-role"
                  className="form-input form-select"
                  value={regRole}
                  onChange={(e) => setRegRole(e.target.value)}
                  disabled={isLoading}
                >
                  <option value="TRADER">Trader (Execution Authority)</option>
                  <option value="RISK_OFFICER">Risk Officer (Oversight &amp; Circuit Breakers)</option>
                  <option value="ADMIN">Desk Supervisor (Admin)</option>
                </select>
              </div>

              <div className="form-group">
                <label htmlFor="reg-desk" className="form-label">
                  Trading Desk
                </label>
                <input
                  id="reg-desk"
                  type="text"
                  className="form-input"
                  placeholder="e.g. EQUITIES_QUANT"
                  value={regDesk}
                  onChange={(e) => setRegDesk(e.target.value)}
                  disabled={isLoading}
                />
              </div>
            </div>

            <div className="form-group">
              <div className="form-label-row">
                <label htmlFor="reg-password" className="form-label">
                  Create Password (min. 6 characters)
                </label>
                <button
                  type="button"
                  className="password-toggle-link"
                  onClick={() => setShowPassword(!showPassword)}
                  tabIndex={-1}
                >
                  {showPassword ? 'Hide password' : 'Show password'}
                </button>
              </div>
              <input
                id="reg-password"
                name="new-password"
                type={showPassword ? 'text' : 'password'}
                autoComplete="new-password"
                className="form-input password-input"
                placeholder="Create secure password"
                value={regPassword}
                onChange={(e) => setRegPassword(e.target.value)}
                required
                disabled={isLoading}
              />
            </div>

            <button
              type="submit"
              className="btn-primary login-submit-btn"
              disabled={isLoading}
            >
              {isLoading ? (
                <span className="spinner-label">
                  <span className="auth-spinner" /> Creating Account...
                </span>
              ) : (
                'Create Trader Account & Enter Terminal'
              )}
            </button>
          </form>
        )}

        {/* Footer info */}
        <div className="login-modal-footer">
          <span>ApexCore v0.1 Institutional Trading Terminal &bull; Virtual Thread Engine</span>
        </div>
      </div>
    </div>
  );
}
