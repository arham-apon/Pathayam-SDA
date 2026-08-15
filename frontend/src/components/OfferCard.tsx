"use client";

import { useEffect, useState } from "react";

import { describeError } from "@/components/states";
import { formatDistance, formatMoney } from "@/lib/money";
import type { Offer } from "@/lib/schemas";

/**
 * Seconds left on an offer, from the absolute expiry rather than a local tick count —
 * a counter that only decrements keeps running while the tab is backgrounded and then
 * shows time the driver does not have.
 */
export function secondsLeft(expiresAt: string, now: number = Date.now()): number {
  const remaining = Math.ceil((new Date(expiresAt).getTime() - now) / 1000);
  return Number.isFinite(remaining) ? Math.max(0, remaining) : 0;
}

export type OfferCardProps = {
  offer: Offer;
  onAccept: (offerId: string) => void;
  onReject: (offerId: string) => void;
  onExpire?: (offerId: string) => void;
  pending?: boolean;
  error?: unknown;
};

export function OfferCard({ offer, onAccept, onReject, onExpire, pending, error }: OfferCardProps) {
  const [remaining, setRemaining] = useState(() => secondsLeft(offer.expiresAt));

  useEffect(() => {
    setRemaining(secondsLeft(offer.expiresAt));
    const timer = setInterval(() => setRemaining(secondsLeft(offer.expiresAt)), 250);
    return () => clearInterval(timer);
  }, [offer.expiresAt]);

  useEffect(() => {
    if (remaining === 0) onExpire?.(offer.offerId);
  }, [remaining, offer.offerId, onExpire]);

  // D39: at zero the card is gone. Leaving it on screen invites an accept that the
  // server will reject anyway.
  if (remaining === 0) return null;

  return (
    <article className="rounded-xl border border-brand/30 bg-white p-4 shadow-sm">
      <header className="flex items-start justify-between gap-3">
        <div>
          <h3 className="font-semibold text-slate-900">New ride offer</h3>
          <p className="text-sm text-slate-600">
            {offer.pickupAddress} → {offer.dropoffAddress}
          </p>
        </div>
        <span
          role="timer"
          aria-label={`${remaining} seconds to respond`}
          className="rounded-full bg-amber-100 px-3 py-1 text-sm font-semibold tabular-nums text-amber-900"
        >
          {remaining}s
        </span>
      </header>

      <dl className="mt-3 grid grid-cols-3 gap-2 text-sm">
        <div>
          <dt className="text-slate-500">Fare</dt>
          <dd className="font-semibold">{formatMoney(offer.estimatedFare)}</dd>
        </div>
        <div>
          <dt className="text-slate-500">Distance</dt>
          <dd>{formatDistance(offer.distanceKm)}</dd>
        </div>
        <div>
          <dt className="text-slate-500">Vehicle</dt>
          <dd>{offer.vehicleType}</dd>
        </div>
      </dl>

      {error ? (
        <p role="alert" className="mt-3 text-sm text-red-700">
          {describeError(error)}
        </p>
      ) : null}

      <div className="mt-4 flex gap-2">
        <button
          type="button"
          className="btn-primary flex-1"
          disabled={pending || remaining === 0}
          onClick={() => onAccept(offer.offerId)}
        >
          {pending ? "Accepting…" : "Accept"}
        </button>
        <button type="button" className="btn-secondary" disabled={pending} onClick={() => onReject(offer.offerId)}>
          Reject
        </button>
      </div>
    </article>
  );
}
