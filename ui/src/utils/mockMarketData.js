/**
 * Generates realistic candlestick and order book data for each ticker
 * so charts and depth books look full, dynamic, and realistic immediately.
 */

export const SYMBOL_CONFIG = {
  AAPL: { basePrice: 182.50, volatility: 0.8, name: 'Apple Inc.' },
  TSLA: { basePrice: 245.80, volatility: 2.2, name: 'Tesla Inc.' },
  MSFT: { basePrice: 415.20, volatility: 1.2, name: 'Microsoft Corp.' },
  GOOGL: { basePrice: 174.60, volatility: 0.9, name: 'Alphabet Inc.' },
  AMZN: { basePrice: 186.40, volatility: 1.1, name: 'Amazon.com Inc.' },
};

/**
 * Generate 60 realistic 1-minute historical candles ending at now.
 */
export function generateHistoricalCandles(symbol, count = 60) {
  const cfg = SYMBOL_CONFIG[symbol] || { basePrice: 150.0, volatility: 1.0 };
  const candles = [];
  const now = Math.floor(Date.now() / 1000);
  const step = 60; // 1-minute bars

  let currentClose = cfg.basePrice - (count * 0.05);

  for (let i = count; i >= 0; i--) {
    const time = now - (i * step);
    const change = (Math.random() - 0.49) * cfg.volatility;
    const open = currentClose;
    const close = Math.max(1, open + change);
    const high = Math.max(open, close) + Math.random() * (cfg.volatility * 0.6);
    const low = Math.min(open, close) - Math.random() * (cfg.volatility * 0.6);
    const volume = Math.floor(1000 + Math.random() * 5000);

    candles.push({
      time,
      open: parseFloat(open.toFixed(2)),
      high: parseFloat(high.toFixed(2)),
      low: parseFloat(low.toFixed(2)),
      close: parseFloat(close.toFixed(2)),
      volume,
    });

    currentClose = close;
  }

  return candles;
}

/**
 * Generate synthetic order book depth if backend book is empty
 */
export function generateSyntheticBook(symbol, lastPrice) {
  const price = lastPrice || SYMBOL_CONFIG[symbol]?.basePrice || 100;
  const asks = [];
  const bids = [];

  for (let i = 1; i <= 12; i++) {
    const askPrice = price + (i * 0.15) + (Math.random() * 0.05);
    const askQty = Math.floor(20 + Math.random() * 150);
    asks.push({ price: parseFloat(askPrice.toFixed(2)), quantity: askQty });

    const bidPrice = price - (i * 0.15) - (Math.random() * 0.05);
    const bidQty = Math.floor(20 + Math.random() * 150);
    bids.push({ price: parseFloat(bidPrice.toFixed(2)), quantity: bidQty });
  }

  return {
    symbol,
    asks,
    bids,
  };
}
