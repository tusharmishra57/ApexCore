/* ═══════════════════════════════════════════════════════════════
   STOMP WebSocket Service for Real-Time Trade Feed
   Connects to Spring Boot's SockJS/STOMP endpoint at /ws
   ═══════════════════════════════════════════════════════════════ */

import { Client } from '@stomp/stompjs';
import SockJS from 'sockjs-client/dist/sockjs';

const WS_URL = new URL(import.meta.env.VITE_WS_URL || '/ws', window.location.origin).toString();

let stompClient = null;
const subscriptions = new Map();
const listeners = {
  onConnect: [],
  onDisconnect: [],
  onError: [],
};

/**
 * Initialize the STOMP WebSocket connection.
 */
export function connect() {
  if (stompClient?.connected) return;

  stompClient = new Client({
    webSocketFactory: () => new SockJS(WS_URL),
    reconnectDelay: 3000,
    heartbeatIncoming: 10000,
    heartbeatOutgoing: 10000,
    debug: (msg) => {
      if (import.meta.env.DEV && msg.includes('CONNECTED')) {
        console.log('[STOMP]', msg);
      }
    },
    onConnect: () => {
      console.log('[WebSocket] STOMP connected');
      listeners.onConnect.forEach(cb => cb());
      // Re-subscribe existing subscriptions after reconnect
      subscriptions.forEach((callback, topic) => {
        stompClient.subscribe(topic, (message) => {
          try {
            callback(JSON.parse(message.body));
          } catch {
            callback(message.body);
          }
        });
      });
    },
    onDisconnect: () => {
      console.log('[WebSocket] STOMP disconnected');
      listeners.onDisconnect.forEach(cb => cb());
    },
    onStompError: (frame) => {
      console.error('[WebSocket] STOMP error', frame.headers.message);
      listeners.onError.forEach(cb => cb(frame));
    },
  });

  stompClient.activate();
}

/**
 * Subscribe to a STOMP topic.
 */
export function subscribe(topic, callback) {
  subscriptions.set(topic, callback);
  if (stompClient?.connected) {
    stompClient.subscribe(topic, (message) => {
      try {
        callback(JSON.parse(message.body));
      } catch {
        callback(message.body);
      }
    });
  }
}

/**
 * Unsubscribe from a topic.
 */
export function unsubscribe(topic) {
  subscriptions.delete(topic);
}

/**
 * Register lifecycle event listeners.
 */
export function onConnect(cb) { listeners.onConnect.push(cb); }
export function onDisconnect(cb) { listeners.onDisconnect.push(cb); }
export function onError(cb) { listeners.onError.push(cb); }

/**
 * Disconnect the WebSocket.
 */
export function disconnect() {
  if (stompClient) {
    stompClient.deactivate();
    stompClient = null;
  }
  subscriptions.clear();
}

/**
 * Get connection status.
 */
export function isConnected() {
  return stompClient?.connected || false;
}
