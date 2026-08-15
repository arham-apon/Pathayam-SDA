/**
 * Live trip tracking over STOMP.
 *
 * Two things this has to get right: reconnect with backoff (a fixed 1 s retry against a
 * service that is actually down is a denial-of-service on your own gateway), and
 * unsubscribe on unmount — a leaked subscription per navigation eats the browser tab.
 */
import { Client, type IMessage, type StompSubscription } from "@stomp/stompjs";
import SockJS from "sockjs-client";

import { API_BASE } from "./api";
import { driverLocation, tripStatus } from "./schemas";

export type ConnectionState = "connecting" | "connected" | "reconnecting" | "closed";

export type TrackerHandlers = {
  onLocation?: (location: { latitude: number; longitude: number; heading?: number }) => void;
  onStatus?: (status: string) => void;
  onConnectionChange?: (state: ConnectionState) => void;
};

const FIRST_DELAY_MS = 1_000;
const MAX_DELAY_MS = 30_000;

export function backoffDelay(attempt: number): number {
  return Math.min(FIRST_DELAY_MS * 2 ** attempt, MAX_DELAY_MS);
}

export function createTripTracker(tripId: string, handlers: TrackerHandlers): () => void {
  let attempt = 0;
  let subscriptions: StompSubscription[] = [];

  const client = new Client({
    webSocketFactory: () => new SockJS(`${API_BASE}/ws`) as unknown as WebSocket,
    reconnectDelay: FIRST_DELAY_MS,
    heartbeatIncoming: 10_000,
    heartbeatOutgoing: 10_000,
    onConnect: () => {
      attempt = 0;
      client.reconnectDelay = FIRST_DELAY_MS;
      handlers.onConnectionChange?.("connected");
      subscriptions = [
        client.subscribe(`/topic/trips/${tripId}/location`, (frame: IMessage) => {
          const parsed = driverLocation.safeParse(safeJson(frame.body));
          if (parsed.success) handlers.onLocation?.(parsed.data);
        }),
        client.subscribe(`/topic/trips/${tripId}/status`, (frame: IMessage) => {
          const body = safeJson(frame.body) as { status?: unknown };
          const parsed = tripStatus.safeParse(body?.status);
          if (parsed.success) handlers.onStatus?.(parsed.data);
        }),
      ];
    },
    onWebSocketClose: () => {
      subscriptions = [];
      // Exponential, capped at 30 s.
      client.reconnectDelay = backoffDelay(attempt);
      attempt += 1;
      handlers.onConnectionChange?.(client.active ? "reconnecting" : "closed");
    },
    onStompError: () => handlers.onConnectionChange?.("reconnecting"),
  });

  handlers.onConnectionChange?.("connecting");
  client.activate();

  return () => {
    subscriptions.forEach((subscription) => subscription.unsubscribe());
    subscriptions = [];
    void client.deactivate();
    handlers.onConnectionChange?.("closed");
  };
}

function safeJson(raw: string): unknown {
  try {
    return JSON.parse(raw);
  } catch {
    return null;
  }
}
