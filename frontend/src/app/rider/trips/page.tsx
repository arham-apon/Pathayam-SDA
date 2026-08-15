"use client";

import { useQuery } from "@tanstack/react-query";
import Link from "next/link";

import { EmptyState, ErrorState, Skeleton, StatusBadge } from "@/components/states";
import { useRequireSession } from "@/components/useSession";
import { api } from "@/lib/api";
import { formatDateTime, formatDistance, formatMoney } from "@/lib/money";
import { page, trip } from "@/lib/schemas";

const tripPage = page(trip);

export default function RiderTripsPage() {
  const session = useRequireSession();
  const trips = useQuery({
    queryKey: ["rider-trips", session?.userId],
    enabled: Boolean(session),
    queryFn: () => api.get("/riders/me/trips?page=0&size=20", tripPage),
  });

  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold">My trips</h1>

      {trips.isPending ? <Skeleton rows={4} /> : null}
      {trips.isError ? <ErrorState error={trips.error} onRetry={() => void trips.refetch()} /> : null}
      {trips.data && trips.data.content.length === 0 ? (
        <EmptyState title="No trips yet" hint="Your completed rides will appear here." />
      ) : null}

      {trips.data && trips.data.content.length > 0 ? (
        <div className="overflow-x-auto rounded-xl border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <caption className="sr-only">Your ride history</caption>
            <thead className="bg-slate-50 text-xs uppercase text-slate-500">
              <tr>
                <th scope="col" className="px-3 py-2">Date</th>
                <th scope="col" className="px-3 py-2">Route</th>
                <th scope="col" className="px-3 py-2">Distance</th>
                <th scope="col" className="px-3 py-2">Fare</th>
                <th scope="col" className="px-3 py-2">Status</th>
                <th scope="col" className="px-3 py-2">Rating</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {trips.data.content.map((row) => (
                <tr key={row.tripId}>
                  <td className="px-3 py-2 whitespace-nowrap">{formatDateTime(row.requestedAt)}</td>
                  <td className="px-3 py-2">
                    <Link href={`/rider/trip/${row.tripId}`} className="font-medium text-brand">
                      {row.pickupAddress} → {row.dropoffAddress}
                    </Link>
                  </td>
                  <td className="px-3 py-2">{formatDistance(row.distanceKm)}</td>
                  <td className="px-3 py-2 font-medium">{formatMoney(row.fare ?? row.estimatedFare)}</td>
                  <td className="px-3 py-2"><StatusBadge status={row.status} /></td>
                  <td className="px-3 py-2">{row.driverRating ? `${row.driverRating}★` : "—"}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : null}
    </div>
  );
}
