import { useEffect, useRef, useState, useMemo } from 'react';
import { createChart, ColorType, CrosshairMode, CandlestickSeries, HistogramSeries } from 'lightweight-charts';
import { generateHistoricalCandles, SYMBOL_CONFIG } from '../utils/mockMarketData';
import { formatPrice } from '../hooks/useTrading';

export default function PriceChart({ trades, symbol }) {
  const containerRef = useRef(null);
  const chartRef = useRef(null);
  const candleSeriesRef = useRef(null);
  const volumeSeriesRef = useRef(null);

  const [timeframe, setTimeframe] = useState('1m');
  const [stats, setStats] = useState({
    last: 0,
    open24h: 0,
    high24h: 0,
    low24h: 0,
    changePct: 0,
  });

  // Keep track of current bars in memory
  const barsRef = useRef([]);

  // Initialize TradingView chart
  useEffect(() => {
    if (!containerRef.current) return;

    const chart = createChart(containerRef.current, {
      layout: {
        background: { type: ColorType.Solid, color: 'transparent' },
        textColor: '#94a3b8',
        fontFamily: "'JetBrains Mono', 'Inter', monospace",
        fontSize: 11,
      },
      grid: {
        vertLines: { color: 'rgba(148, 163, 184, 0.05)' },
        horzLines: { color: 'rgba(148, 163, 184, 0.05)' },
      },
      crosshair: {
        mode: CrosshairMode.Normal,
        vertLine: {
          color: 'rgba(99, 102, 241, 0.5)',
          width: 1,
          style: 2,
          labelBackgroundColor: '#6366f1',
        },
        horzLine: {
          color: 'rgba(99, 102, 241, 0.5)',
          width: 1,
          style: 2,
          labelBackgroundColor: '#6366f1',
        },
      },
      timeScale: {
        borderColor: 'rgba(148, 163, 184, 0.12)',
        timeVisible: true,
        secondsVisible: false,
        barSpacing: 10,
      },
      rightPriceScale: {
        borderColor: 'rgba(148, 163, 184, 0.12)',
        scaleMargins: { top: 0.1, bottom: 0.22 },
      },
    });

    // Candlestick Series
    const candleSeries = chart.addSeries(CandlestickSeries, {
      upColor: '#22c55e',
      downColor: '#ef4444',
      borderVisible: false,
      wickUpColor: '#22c55e',
      wickDownColor: '#ef4444',
    });

    // Volume Series
    const volumeSeries = chart.addSeries(HistogramSeries, {
      priceFormat: { type: 'volume' },
      priceScaleId: 'volume',
    });
    chart.priceScale('volume').applyOptions({
      scaleMargins: { top: 0.82, bottom: 0 },
    });

    chartRef.current = chart;
    candleSeriesRef.current = candleSeries;
    volumeSeriesRef.current = volumeSeries;

    // Responsive resize
    const observer = new ResizeObserver((entries) => {
      const { width, height } = entries[0].contentRect;
      if (width > 0 && height > 0) {
        chart.applyOptions({ width, height });
      }
    });
    observer.observe(containerRef.current);

    return () => {
      observer.disconnect();
      chart.remove();
    };
  }, []);

  // When symbol changes, populate historical candles
  useEffect(() => {
    if (!candleSeriesRef.current || !volumeSeriesRef.current) return;

    const initialCandles = generateHistoricalCandles(symbol, 80);
    barsRef.current = initialCandles;

    candleSeriesRef.current.setData(
      initialCandles.map(c => ({
        time: c.time,
        open: c.open,
        high: c.high,
        low: c.low,
        close: c.close,
      }))
    );

    volumeSeriesRef.current.setData(
      initialCandles.map(c => ({
        time: c.time,
        value: c.volume,
        color: c.close >= c.open ? 'rgba(34, 197, 94, 0.35)' : 'rgba(239, 68, 68, 0.35)',
      }))
    );

    if (initialCandles.length > 0) {
      const first = initialCandles[0];
      const last = initialCandles[initialCandles.length - 1];
      const highs = initialCandles.map(c => c.high);
      const lows = initialCandles.map(c => c.low);

      setStats({
        last: last.close,
        open24h: first.open,
        high24h: Math.max(...highs),
        low24h: Math.min(...lows),
        changePct: ((last.close - first.open) / first.open) * 100,
      });

      chartRef.current?.timeScale().fitContent();
    }
  }, [symbol]);

  // When live trades arrive, update the latest candle in real-time
  useEffect(() => {
    if (!trades?.length || !candleSeriesRef.current || !barsRef.current.length) return;

    const symbolTrades = trades.filter(t => t.symbol === symbol);
    if (!symbolTrades.length) return;

    const latestTrade = symbolTrades[0];
    const tradePrice = parseFloat(latestTrade.price);
    const tradeQty = parseFloat(latestTrade.quantity || latestTrade.qty || 1);

    if (isNaN(tradePrice) || tradePrice <= 0) return;

    const currentBars = [...barsRef.current];
    const lastBar = { ...currentBars[currentBars.length - 1] };

    lastBar.close = tradePrice;
    lastBar.high = Math.max(lastBar.high, tradePrice);
    lastBar.low = Math.min(lastBar.low, tradePrice);
    lastBar.volume += tradeQty;

    currentBars[currentBars.length - 1] = lastBar;
    barsRef.current = currentBars;

    candleSeriesRef.current.update({
      time: lastBar.time,
      open: lastBar.open,
      high: lastBar.high,
      low: lastBar.low,
      close: lastBar.close,
    });

    volumeSeriesRef.current.update({
      time: lastBar.time,
      value: lastBar.volume,
      color: lastBar.close >= lastBar.open ? 'rgba(34, 197, 94, 0.4)' : 'rgba(239, 68, 68, 0.4)',
    });

    setStats(prev => ({
      ...prev,
      last: tradePrice,
      high24h: Math.max(prev.high24h, tradePrice),
      low24h: Math.min(prev.low24h, tradePrice),
      changePct: prev.open24h > 0 ? ((tradePrice - prev.open24h) / prev.open24h) * 100 : 0,
    }));
  }, [trades, symbol]);

  const isPositive = stats.changePct >= 0;
  const companyName = SYMBOL_CONFIG[symbol]?.name || 'Apex Asset';

  return (
    <div className="chart-card">
      {/* Top Chart Stats Header */}
      <div className="chart-header-bar">
        <div className="chart-meta">
          <div className="chart-title-group">
            <span className="chart-ticker">{symbol}</span>
            <span className="chart-company">{companyName}</span>
          </div>

          <div className="chart-price-display">
            <span className="chart-current-price mono">
              ${formatPrice(stats.last)}
            </span>
            <span className={`chart-badge-change ${isPositive ? 'positive' : 'negative'}`}>
              {isPositive ? '▲ +' : '▼ '}
              {stats.changePct.toFixed(2)}%
            </span>
          </div>
        </div>

        {/* 24h Stats Ribbon */}
        <div className="chart-stat-chips">
          <div className="stat-chip">
            <span className="chip-label">24H HIGH</span>
            <span className="chip-val mono">${formatPrice(stats.high24h)}</span>
          </div>
          <div className="stat-chip">
            <span className="chip-label">24H LOW</span>
            <span className="chip-val mono">${formatPrice(stats.low24h)}</span>
          </div>
          <div className="stat-chip">
            <span className="chip-label">24H OPEN</span>
            <span className="chip-val mono">${formatPrice(stats.open24h)}</span>
          </div>
        </div>

        {/* Timeframe selector buttons */}
        <div className="timeframe-group">
          {['1m', '5m', '15m', '1h', '1D'].map(tf => (
            <button
              key={tf}
              className={`tf-btn ${timeframe === tf ? 'active' : ''}`}
              onClick={() => setTimeframe(tf)}
            >
              {tf}
            </button>
          ))}
        </div>
      </div>

      {/* Chart Canvas */}
      <div className="chart-body" ref={containerRef} />
    </div>
  );
}
