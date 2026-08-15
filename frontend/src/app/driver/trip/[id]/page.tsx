"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import dynamic from "next/dynamic";
import { useParams } from "next/navigation";

import { ErrorState, Panel, Skeleton, StatusBadge, describeError } from "@/components/states";
import { useRequireSession } from "@/components/useSession";
import { api } from "@/lib/api";
import { formatDistance, formatMoney } from "@/lib/money";
import { trip } from "@/lib/schemas";

const MapView = dynamic(() => import("@/components/MapView"), { ssr: false });

/** Each action is legal from exactly one status; the buttons mirror that state machine
 *  so a driver cannot fire a transition the server will reject. */
const ACTIONS = [
  { action: "arrive", label: "I have arrived", from: ["MATCHED"] },
  { action: "start", label: "Start trip", from: ["ARRIVED", "DRIVER_ARRIVED"] },
  { action: "complete", label: "Complete trip", from: ["ONGOING"] },
];

export default function DriverTripPage() {
  const session = useRequireSession();
  const { id } = useParams<{ id: string }>();
  const queryClient = useQueryClient();

  const detail = useQuery({
    queryKey: ["trip", id],
    enabled: Boolean(session && id),
    queryFn: () => api.get(`/trips/${id}`, trip),
  });

  const transition = useMutation({
    mutationFn: (action: string) => api.post(`/trips/${id}/${action}`, {}),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["trip", id] }),
  });

  if (detail.isPending) return <Skeleton rows={5} />;
  if (detail.isError) return <ErrorState error={detail.error} onRetry={() => void detail.refetch()} />;

  const data = detail.data;

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-2">
        <h1 className="text-2xl font-semibold">Current trip</h1>
        <StatusBadge status={data.status} />
      </div>

      <MapView
        pickup={{ lat: data.pickupLatitude, lng: data.pickupLongitude }}
        dropoff={{ lat: data.dropoffLatitude, lng: data.dropoffLongitude }}
      />

      <Panel title="Route">
        <dl className="grid grid-cols-2 gap-3 text-sm sm:grid-cols-4">
          <div>
            <dt className="text-slate-500">Pickup</dt>
            <dd>{data.pickupAddress}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Dropoff</dt>
            <dd>{data.dropoffAddress}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Distance</dt>
            <dd>{formatDistance(data.distanceKm)}</dd>
          </div>
          <div>
            <dt className="text-slate-500">Fare</dt>
            <dd className="font-semibold">{formatMoney(data.fare ?? data.estimatedFare)}</dd>
          </div>
        </dl>
      </Panel>

      <Panel title="Next step">
        <div className="flex flex-wrap gap-2">
          {ACTIONS.map(({ action, label, from }) => (
            <button
              key={action}
              type="button"
              className="btn-primary"
              disabled={!from.includes(data.status) || transition.isPending}
              onClick={() => transition.mutate(action)}
            >
              {label}
            </button>
          ))}
        </div>
        {transition.isError ? (
          <p role="alert" className="mt-3 text-sm text-red-700">{describeError(transition.error)}</p>
        ) : null}
      </Panel>
    </div>
  );
}
