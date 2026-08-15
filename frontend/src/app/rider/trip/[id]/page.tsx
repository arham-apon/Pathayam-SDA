"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import dynamic from "next/dynamic";
import { useParams } from "next/navigation";
import { useEffect, useState } from "react";

import type { Point } from "@/components/MapView";
import { ErrorState, Panel, Skeleton, StatusBadge, describeError } from "@/components/states";
import { useRequireSession } from "@/components/useSession";
import { api } from "@/lib/api";
import { formatDistance, formatMoney } from "@/lib/money";
import { trip } from "@/lib/schemas";
import { createTripTracker, type ConnectionState } from "@/lib/ws";

const MapView = dynamic(() => import("@/components/MapView"), { ssr: false });

const TIMELINE = ["PENDING", "MATCHED", "DRIVER_ARRIVED", "ONGOING", "COMPLETED", "PAID"];

export default function RiderTripPage() {
  const session = useRequireSession();
  const { id } = useParams<{ id: string }>();
  const queryClient = useQueryClient();
  const [driver, setDriver] = useState<Point | null>(null);
  const [connection, setConnection] = useState<ConnectionState>("connecting");
  const [score, setScore] = useState(5);

  const detail = useQuery({
    queryKey: ["trip", id],
    enabled: Boolean(session && id),
    queryFn: () => api.get(`/trips/${id}`, trip),
  });

  useEffect(() => {
    if (!session || !id) return;
    // The teardown unsubscribes and deactivates — a leaked STOMP subscription per
    // navigation would pile up for the life of the tab.
    return createTripTracker(id, {
      onLocation: (location) => setDriver({ lat: location.latitude, lng: location.longitude }),
      onStatus: () => void queryClient.invalidateQueries({ queryKey: ["trip", id] }),
      onConnectionChange: setConnection,
    });
  }, [id, queryClient, session]);

  const cancel = useMutation({
    mutationFn: () => api.post(`/trips/${id}/cancel`, {}),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["trip", id] }),
  });

  const rate = useMutation({
    mutationFn: () => api.post(`/trips/${id}/rate`, { score }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["trip", id] }),
  });

  if (detail.isPending) return <Skeleton rows={5} />;
  if (detail.isError) return <ErrorState error={detail.error} onRetry={() => void detail.refetch()} />;

  const data = detail.data;
  const finished = data.status === "COMPLETED" || data.status === "PAID";
  const cancellable = ["PENDING", "MATCHED", "DRIVER_ARRIVED", "ARRIVED"].includes(data.status);

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-2">
        <h1 className="text-2xl font-semibold">Your trip</h1>
        <StatusBadge status={data.status} />
        {connection !== "connected" ? (
          <span className="rounded-full bg-amber-100 px-2 py-0.5 text-xs text-amber-800" role="status">
            {connection === "closed" ? "Live updates off" : "Reconnecting…"}
          </span>
        ) : null}
      </div>

      <MapView
        pickup={{ lat: data.pickupLatitude, lng: data.pickupLongitude }}
        dropoff={{ lat: data.dropoffLatitude, lng: data.dropoffLongitude }}
        driver={driver ?? (data.driverLocation ? { lat: data.driverLocation.latitude, lng: data.driverLocation.longitude } : null)}
      />

      <Panel title="Progress">
        <ol className="flex flex-wrap gap-2 text-xs">
          {TIMELINE.map((step) => {
            const reached = TIMELINE.indexOf(data.status) >= TIMELINE.indexOf(step);
            return (
              <li
                key={step}
                aria-current={data.status === step ? "step" : undefined}
                className={`rounded-full px-2 py-1 ${reached ? "bg-brand text-white" : "bg-slate-100 text-slate-500"}`}
              >
                {step}
              </li>
            );
          })}
        </ol>
        <dl className="mt-4 grid grid-cols-2 gap-3 text-sm sm:grid-cols-4">
          <div>
            <dt className="text-slate-500">Fare</dt>
            <dd className="font-semibold">{formatMoney(data.fare ?? data.estimatedFare)}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Distance</dt>
            <dd>{formatDistance(data.distanceKm)}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Pickup</dt>
            <dd>{data.pickupAddress}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Dropoff</dt>
            <dd>{data.dropoffAddress}</dd>
          </div>
        </dl>
      </Panel>

      {cancellable ? (
        <Panel title="Change of plan?">
          <p className="mb-3 text-sm text-slate-600">
            Cancelling is free until the driver arrives. After that a cancellation fee applies.
          </p>
          <button type="button" className="btn-secondary" disabled={cancel.isPending} onClick={() => cancel.mutate()}>
            {cancel.isPending ? "Cancelling…" : "Cancel trip"}
          </button>
          {cancel.isError ? (
            <p role="alert" className="mt-2 text-sm text-red-700">{describeError(cancel.error)}</p>
          ) : null}
        </Panel>
      ) : null}

      {finished && data.driverRating === null ? (
        <Panel title="Rate your driver">
          <div className="flex items-center gap-3">
            <label className="label mb-0" htmlFor="score">Score</label>
            <select id="score" className="field w-24" value={score} onChange={(event) => setScore(Number(event.target.value))}>
              {[5, 4, 3, 2, 1].map((value) => (
                <option key={value} value={value}>{value}★</option>
              ))}
            </select>
            <button type="button" className="btn-primary" disabled={rate.isPending} onClick={() => rate.mutate()}>
              Submit
            </button>
          </div>
          {rate.isError ? (
            <p role="alert" className="mt-2 text-sm text-red-700">{describeError(rate.error)}</p>
          ) : null}
        </Panel>
      ) : null}
    </div>
  );
}
