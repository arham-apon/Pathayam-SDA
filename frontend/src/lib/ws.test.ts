import { beforeEach, describe, expect, it, vi } from "vitest";

type Handler = (frame: { body: string }) => void;

const activate = vi.fn();
const deactivate = vi.fn(() => Promise.resolve());
const unsubscribe = vi.fn();

/** The most recently constructed fake client, with the config and topic handlers it saw. */
let client: { config: Record<string, unknown>; topics: Map<string, Handler>; reconnectDelay: number };

vi.mock("sockjs-client", () => ({ default: vi.fn(() => ({})) }));
vi.mock("@stomp/stompjs", () => ({
  Client: class {
    active = true;
    reconnectDelay = 0;
    topics = new Map<string, Handler>();
    activate = activate;
    deactivate = deactivate;
    subscribe = (topic: string, handler: Handler) => {
      this.topics.set(topic, handler);
      return { unsubscribe };
    };
    constructor(public config: Record<string, unknown>) {
      client = this as unknown as typeof client;
    }
  },
}));

const { backoffDelay, createTripTracker } = await import("./ws");

const open = () => (client.config.onConnect as () => void)();
const drop = () => (client.config.onWebSocketClose as () => void)();

beforeEach(() => {
  activate.mockClear();
  deactivate.mockClear();
  unsubscribe.mockClear();
});

describe("reconnect backoff (D41)", () => {
  it("doubles from one second", () => {
    expect(backoffDelay(0)).toBe(1_000);
    expect(backoffDelay(1)).toBe(2_000);
    expect(backoffDelay(2)).toBe(4_000);
    expect(backoffDelay(3)).toBe(8_000);
  });

  it("is capped at thirty seconds however long the outage lasts", () => {
    expect(backoffDelay(5)).toBe(30_000);
    expect(backoffDelay(50)).toBe(30_000);
  });

  it("never returns zero, which would be a hot reconnect loop", () => {
    for (let attempt = 0; attempt < 20; attempt += 1) {
      expect(backoffDelay(attempt)).toBeGreaterThanOrEqual(1_000);
    }
  });

  it("applies the growing delay to the client on each drop, and resets on reconnect", () => {
    const onConnectionChange = vi.fn();
    createTripTracker("trip-1", { onConnectionChange });

    drop();
    expect(client.reconnectDelay).toBe(1_000);
    drop();
    expect(client.reconnectDelay).toBe(2_000);
    drop();
    expect(client.reconnectDelay).toBe(4_000);
    expect(onConnectionChange).toHaveBeenLastCalledWith("reconnecting");

    open(); // the connection comes back — the next outage starts from one second again
    expect(client.reconnectDelay).toBe(1_000);
    expect(onConnectionChange).toHaveBeenLastCalledWith("connected");
  });
});

describe("createTripTracker", () => {
  it("activates a client and reports the connecting state", () => {
    const onConnectionChange = vi.fn();
    createTripTracker("trip-1", { onConnectionChange });
    expect(activate).toHaveBeenCalledTimes(1);
    expect(onConnectionChange).toHaveBeenCalledWith("connecting");
  });

  it("subscribes to the location and status topics for that trip only", () => {
    createTripTracker("trip-42", {});
    open();
    expect([...client.topics.keys()]).toEqual([
      "/topic/trips/trip-42/location",
      "/topic/trips/trip-42/status",
    ]);
  });

  it("passes a valid location frame to the handler", () => {
    const onLocation = vi.fn();
    createTripTracker("trip-1", { onLocation });
    open();

    client.topics.get("/topic/trips/trip-1/location")!({
      body: JSON.stringify({ latitude: 23.78, longitude: 90.4, heading: 45 }),
    });
    expect(onLocation).toHaveBeenCalledWith({ latitude: 23.78, longitude: 90.4, heading: 45 });
  });

  it("drops a malformed frame instead of throwing inside the socket callback", () => {
    const onLocation = vi.fn();
    const onStatus = vi.fn();
    createTripTracker("trip-1", { onLocation, onStatus });
    open();

    const location = client.topics.get("/topic/trips/trip-1/location")!;
    const status = client.topics.get("/topic/trips/trip-1/status")!;
    expect(() => location({ body: "not json" })).not.toThrow();
    expect(() => location({ body: JSON.stringify({ latitude: "north" }) })).not.toThrow();
    expect(() => status({ body: JSON.stringify({ status: "NOT_A_STATUS" }) })).not.toThrow();
    expect(onLocation).not.toHaveBeenCalled();
    expect(onStatus).not.toHaveBeenCalled();
  });

  it("D42: the teardown unsubscribes every subscription and deactivates the client", () => {
    const onConnectionChange = vi.fn();
    const stop = createTripTracker("trip-1", { onConnectionChange });
    open();

    stop(); // what React runs when the trip page unmounts

    // Two topics. A leaked subscription per navigation piles up for the life of the tab.
    expect(unsubscribe).toHaveBeenCalledTimes(2);
    expect(deactivate).toHaveBeenCalledTimes(1);
    expect(onConnectionChange).toHaveBeenLastCalledWith("closed");
  });

  it("D42: tearing down before the connection opens still deactivates the client", () => {
    const stop = createTripTracker("trip-1", {});
    stop();
    expect(unsubscribe).not.toHaveBeenCalled();
    expect(deactivate).toHaveBeenCalledTimes(1);
  });
});
