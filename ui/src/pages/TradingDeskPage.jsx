import { useState } from 'react';
import OrderBook from '../components/OrderBook';
import PriceChart from '../components/PriceChart';
import TradeForm from '../components/TradeForm';
import RecentTrades from '../components/RecentTrades';

export default function TradingDeskPage({
  activeSymbol,
  orderBook,
  trades,
  onOrderSubmitted,
  onSelectTrade,
  addToast,
  onOpenLogin,
}) {
  const [bottomDeskTab, setBottomDeskTab] = useState('trades'); // 'trades' | 'ledger'

  const handlePriceClick = (price) => {
    if (window.__apexSetTradePrice) {
      window.__apexSetTradePrice(price);
    }
  };

  return (
    <div className="trading-desk-layout">
      {/* Column 1: Order Book */}
      <aside className="desk-left-col">
        <OrderBook
          data={orderBook}
          symbol={activeSymbol}
          onPriceClick={handlePriceClick}
        />
      </aside>

      {/* Column 2: Center Chart & Bottom Activity Feed */}
      <section className="desk-center-col">
        {/* Upper: High-Resolution Candlestick Chart */}
        <div className="desk-chart-container">
          <PriceChart trades={trades} symbol={activeSymbol} />
        </div>

        {/* Lower: Market Activity / Executed Trades / Ledger */}
        <div className="desk-bottom-activity">
          <RecentTrades
            trades={trades}
            activeSymbol={activeSymbol}
            onSelectTrade={onSelectTrade}
          />
        </div>
      </section>

      {/* Column 3: Order Entry Desk */}
      <aside className="desk-right-col">
        <TradeForm
          symbol={activeSymbol}
          onOrderSubmitted={onOrderSubmitted}
          addToast={addToast}
          onOpenLogin={onOpenLogin}
        />
      </aside>
    </div>
  );
}
