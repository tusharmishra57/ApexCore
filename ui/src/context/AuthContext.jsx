import { createContext, useContext, useState, useEffect, useCallback } from 'react';
import * as api from '../services/api';

const AuthContext = createContext(null);

export function AuthProvider({ children }) {
  const [user, setUser] = useState(() => {
    try {
      const saved = localStorage.getItem('apex_user');
      return saved ? JSON.parse(saved) : null;
    } catch {
      return null;
    }
  });
  const [token, setToken] = useState(() => localStorage.getItem('apex_auth_token'));
  const [isLoading, setIsLoading] = useState(true);
  const [isLoginModalOpen, setIsLoginModalOpen] = useState(false);
  const [demoAccounts, setDemoAccounts] = useState([]);

  // Load demo accounts for 1-click presets
  useEffect(() => {
    api.getDemoAccounts()
      .then(accounts => setDemoAccounts(accounts))
      .catch(err => {
        console.warn('Failed to fetch demo accounts from backend, using defaults', err);
        setDemoAccounts([
          {
            username: 'trader1',
            password: 'Trader@123',
            fullName: 'Sarah Chen',
            role: 'TRADER',
            desk: 'HIGH_FREQ_EQUITIES',
            title: 'Senior Quant Trader',
            buyingPowerFormatted: '$10,000,000.00',
            description: 'Execution authority for market and limit orders across all active tickers.',
          },
          {
            username: 'risk_officer',
            password: 'Risk@123',
            fullName: 'Marcus Vance',
            role: 'RISK_OFFICER',
            desk: 'RISK_OVERSIGHT',
            title: 'Chief Risk Officer',
            buyingPowerFormatted: '$0.00 (Oversight)',
            description: 'Authorized to trip/resume circuit breakers, trigger emergency kill switch, and audit ledger.',
          },
          {
            username: 'admin',
            password: 'Admin@123',
            fullName: 'Elena Rostova',
            role: 'ADMIN',
            desk: 'EXECUTIVE_DESK',
            title: 'Desk Supervisor',
            buyingPowerFormatted: '$25,000,000.00',
            description: 'Unrestricted supervisory privileges across trading, risk guardrails, and system ledger.',
          },
        ]);
      });
  }, []);

  // Validate session on mount
  useEffect(() => {
    async function verifySession() {
      const storedToken = api.getAuthToken();
      if (!storedToken) {
        setIsLoading(false);
        return;
      }

      try {
        const currentUser = await api.getMe();
        if (currentUser && currentUser.username) {
          setUser(currentUser);
          localStorage.setItem('apex_user', JSON.stringify(currentUser));
        } else {
          // Token invalid
          setUser(null);
          setToken(null);
          api.setAuthToken(null);
          localStorage.removeItem('apex_user');
        }
      } catch (err) {
        console.warn('Session verification warning:', err.message);
        // If server is unreachable or token expired, keep cached user if available or clear
      } finally {
        setIsLoading(false);
      }
    }

    verifySession();
  }, []);

  const loginUser = useCallback(async (usernameOrEmail, password) => {
    const res = await api.login(usernameOrEmail, password);
    if (res?.user && res?.token) {
      setUser(res.user);
      setToken(res.token);
      localStorage.setItem('apex_user', JSON.stringify(res.user));
      setIsLoginModalOpen(false);
      return res.user;
    }
    throw new Error('Invalid response from authentication server');
  }, []);

  const registerUser = useCallback(async (data) => {
    const res = await api.register(data);
    if (res?.user && res?.token) {
      setUser(res.user);
      setToken(res.token);
      localStorage.setItem('apex_user', JSON.stringify(res.user));
      setIsLoginModalOpen(false);
      return res.user;
    }
    throw new Error('Registration failed');
  }, []);

  const logoutUser = useCallback(async () => {
    try {
      await api.logout();
    } catch {
      // Ignore network errors during logout
    } finally {
      setUser(null);
      setToken(null);
      localStorage.removeItem('apex_user');
      localStorage.removeItem('apex_auth_token');
    }
  }, []);

  const openLoginModal = useCallback(() => setIsLoginModalOpen(true), []);
  const closeLoginModal = useCallback(() => setIsLoginModalOpen(false), []);

  const value = {
    user,
    token,
    isAuthenticated: !!user,
    isLoading,
    isLoginModalOpen,
    openLoginModal,
    closeLoginModal,
    login: loginUser,
    register: registerUser,
    logout: logoutUser,
    demoAccounts,
  };

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth() {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
}
