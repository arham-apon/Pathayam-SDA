"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import dynamic from "next/dynamic";
import { useRouter } from "next/navigation";
import { useEffect, useMemo, useState } from "react";

import type { Point } from "@/components/MapView";
import { ErrorState, Panel, Skeleton, describeError } from "@/components/states";
import { useRequireSession } from "@/components/useSession";
import { api } from "@/lib/api";
import { formatDistance, formatMoney } from "@/lib/money";
import { fareEstimate, rideRequest, riderProfile, type VehicleType } from "@/lib/schemas";

// Leaflet touches `window` at import time, so it can never be server-rendered.
const MapView = dynamic(() => import("@/components/MapView"), {
  ssr: false,
  loading: () => <div className="h-72 animate-pulse rounded-xl bg-slate-200" />,
});

const VEHICLES: VehicleType[] = ["BIKE", "CNG", "CAR", "PREMIUM"];

export default function RiderPage() {
  const session = useRequireSession();
  const router = useRouter();
  const [pickup, setPickup] = useState<Point | null>({ lat: 23.7808, lng: 90.4074 });
  const [dropoff, setDropoff] = useState<Point | null>({ lat: 23.7509, lng: 90.3934 });
  const [picking, setPicking] = useState<"pickup" | "dropoff">("dropoff");
  const [vehicle, setVehicle] = useState<VehicleType>("CAR");
  const [pickupAddress, setPickupAddress] = useState("Gulshan 2 Circle");
  const [dropoffAddress, setDropoffAddress] = useState("Dhanmondi 27");

  const profile = useQuery({
    queryKey: ["rider", session?.userId],
    enabled: Boolean(session),
    queryFn: () => api.get("/riders/me", riderProfile),
  });

  const body = useMemo(
    () =>
      pickup && dropoff
        ? {
            pickupLatitude: pickup.lat,
            pickupLongitude: pickup.lng,
            dropoffLatitude: dropoff.lat,
            dropoffLongitude: dropoff.lng,
            vehicleType: vehicle,
          }
        : null,
    [pickup, dropoff, vehicle],
  );

  const estimate = useQuery({
    queryKey: ["fare-estimate", body],
    enabled: Boolean(session && body),
    queryFn: () => api.post("/riders/me/fare-estimate", body, fareEstimate),
  });

  const [requestId, setRequestId] = useState<string | null>(null);

  const request = useMutation({
    mutationFn: () =>
      api.post("/riders/me/requests", { ...body, pickupAddress, dropoffAddress }, rideRequest),
    onSuccess: (created) => setRequestId(created.rideRequestId),
  });

  // A request is PENDING until matching finds a driver, so the rider waits here rather
  // than being sent to a trip page for a trip that does not exist yet.
  const pending = useQuery({
    queryKey: ["ride-request", requestId],
    enabled: Boolean(requestId),
    refetchInterval: 2000,
    queryFn: () => api.get(`/riders/me/requests/${requestId}`, rideRequest),
  });

  useEffect(() => {
    if (pending.data?.tripId) router.push(`/rider/trip/${pending.data.tripId}`);
  }, [pending.data?.tripId, router]);

  if (!session) return <Skeleton rows={4} />;

  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold">
        Book a ride{profile.data ? `, ${profile.data.fullName.split(" ")[0]}` : ""}
      </h1>

      <MapView
        pickup={pickup}
        dropoff={dropoff}
        onPick={(point) => (picking === "pickup" ? setPickup(point) : setDropoff(point))}
      />

      <Panel title="Where to?">
        <div className="grid gap-3 sm:grid-cols-2">
          <div>
            <label className="label" htmlFor="pickup">
              Pickup
            </label>
            <input
              id="pickup"
              className="field"
              value={pickupAddress}
              onFocus={() => setPicking("pickup")}
              onChange={(event) => setPickupAddress(event.target.value)}
            />
          </div>
          <div>
            <label className="label" htmlFor="dropoff">
              Dropoff
            </label>
            <input
              id="dropoff"
              className="field"
              value={dropoffAddress}
              onFocus={() => setPicking("dropoff")}
              onChange={(event) => setDropoffAddress(event.target.value)}
            />
          </div>
        </div>
        <p className="mt-2 text-xs text-slate-500">
          Tap the map to set the {picking === "pickup" ? "pickup" : "dropoff"} point.
        </p>

        <fieldset className="mt-4">
          <legend className="label">Vehicle</legend>
          <div className="flex flex-wrap gap-2">
            {VEHICLES.map((option) => (
              <button
                key={option}
                type="button"
                aria-pressed={vehicle === option}
                onClick={() => setVehicle(option)}
                className={vehicle === option ? "btn-primary" : "btn-secondary"}
              >
                {option}
              </button>
            ))}
          </div>
        </fieldset>
      </Panel>

      {requestId ? (
        <Panel title="Your request">
          <p role="status" className="text-sm font-medium text-slate-800">
            {pending.data?.status === "CANCELLED_BY_RIDER"
              ? "Request cancelled."
              : "Searching for a driver…"}
          </p>
          <p className="mt-1 text-xs text-slate-500">Request {requestId}</p>
          <button
            type="button"
            className="btn-secondary mt-3"
            onClick={() => {
              void api.post(`/riders/me/requests/${requestId}/cancel`, {});
              setRequestId(null);
            }}
          >
            Cancel request
          </button>
        </Panel>
      ) : null}

      <Panel title="Fare estimate">
        {estimate.isPending ? <Skeleton rows={1} /> : null}
        {estimate.isError ? <ErrorState error={estimate.error} onRetry={() => void estimate.refetch()} /> : null}
        {estimate.data ? (
          <dl className="grid grid-cols-2 gap-3 text-sm sm:grid-cols-4">
            <div>
              <dt className="text-slate-500">Fare</dt>
              <dd className="text-lg font-semibold">{formatMoney(estimate.data.estimatedFare)}</dd>
            </div>
            <div>
              <dt className="text-slate-500">Distance</dt>
              <dd>{formatDistance(estimate.data.distanceKm)}</dd>
            </div>
            <div>
              <dt className="text-slate-500">Duration</dt>
              <dd>{estimate.data.estimatedDurationMinutes} min</dd>
            </div>
            <div>
              <dt className="text-slate-500">Surge</dt>
              <dd>{estimate.data.surgeMultiplier}×</dd>
            </div>
          </dl>
        ) : null}
        {request.isError ? (
          <p role="alert" className="mt-3 text-sm text-red-700">
            {describeError(request.error)}
          </p>
        ) : null}
        <button
          type="button"
          className="btn-primary mt-4 w-full"
          disabled={!estimate.data || request.isPending}
          onClick={() => request.mutate()}
        >
          {request.isPending ? "Requesting…" : "Request ride"}
        </button>
      </Panel>
    </div>
  );
}
