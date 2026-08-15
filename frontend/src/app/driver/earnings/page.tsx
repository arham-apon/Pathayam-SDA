"use client";

import { useQuery } from "@tanstack/react-query";
import { useState } from "react";

import { EmptyState, ErrorState, Panel, Skeleton, StatusBadge } from "@/components/states";
import { useRequireSession } from "@/components/useSession";
import { api } from "@/lib/api";
import { formatDateTime, formatDistance, formatMoney } from "@/lib/money";
import { earnings } from "@/lib/schemas";

function isoDay(offsetDays: number): string {
  const day = new Date(Date.now() + offsetDays * 86_400_000);
  return day.toISOString().slice(0, 10);
}

export default function EarningsPage() {
  const session = useRequireSession();
  const [from, setFrom] = useState(isoDay(-30));
  const [to, setTo] = useState(isoDay(1));

  const summary = useQuery({
    queryKey: ["earnings", session?.userId, from, to],
    enabled: Boolean(session),
    queryFn: () => api.get(`/drivers/me/earnings?from=${from}&to=${to}`, earnings),
  });

  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold">Earnings</h1>

      <Panel title="Date range">
        <div className="flex flex-wrap gap-3">
          <div>
            {/* A native date input rather than a picker library. */}
            <label className="label" htmlFor="from">From</label>
            <input id="from" type="date" className="field" value={from} onChange={(event) => setFrom(event.target.value)} />
          </div>
          <div>
            <label className="label" htmlFor="to">To</label>
            <input id="to" type="date" className="field" value={to} onChange={(event) => setTo(event.target.value)} />
          </div>
        </div>
      </Panel>

      {summary.isPending ? <Skeleton rows={3} /> : null}
      {summary.isError ? <ErrorState error={summary.error} onRetry={() => void summary.refetch()} /> : null}

      {summary.data ? (
        <>
          <Panel title="Summary">
            <dl className="grid grid-cols-2 gap-4 text-sm sm:grid-cols-4">
              <div>
                <dt className="text-slate-500">Trips</dt>
                <dd className="text-lg font-semibold">{summary.data.tripCount}</dd>
              </div>
              <div>
                <dt className="text-slate-500">Gross</dt>
                <dd className="text-lg font-semibold">{formatMoney(summary.data.grossEarnings)}</dd>
              </div>
              <div>
                <dt className="text-slate-500">Platform (20%)</dt>
                <dd>{formatMoney(summary.data.platformCommission)}</dd>
              </div>
              <div>
                <dt className="text-slate-500">You keep (80%)</dt>
                <dd className="text-lg font-semibold text-brand">{formatMoney(summary.data.netEarnings)}</dd>
              </div>
            </dl>
          </Panel>

          <Panel title="Trips in range">
            {summary.data.trips.length === 0 ? (
              <EmptyState title="No paid trips in this range" hint="Widen the dates to see more." />
            ) : (
              <div className="overflow-x-auto">
                <table className="w-full text-left text-sm">
                  <caption className="sr-only">Paid trips between {from} and {to}</caption>
                  <thead className="bg-slate-50 text-xs uppercase text-slate-500">
                    <tr>
                      <th scope="col" className="px-3 py-2">Completed</th>
                      <th scope="col" className="px-3 py-2">Route</th>
                      <th scope="col" className="px-3 py-2">Distance</th>
                      <th scope="col" className="px-3 py-2">Fare</th>
                      <th scope="col" className="px-3 py-2">Status</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100">
                    {summary.data.trips.map((row) => (
                      <tr key={row.tripId}>
                        <td className="px-3 py-2 whitespace-nowrap">{formatDateTime(row.completedAt)}</td>
                        <td className="px-3 py-2">{row.pickupAddress} → {row.dropoffAddress}</td>
                        <td className="px-3 py-2">{formatDistance(row.distanceKm)}</td>
                        <td className="px-3 py-2 font-medium">{formatMoney(row.fare)}</td>
                        <td className="px-3 py-2"><StatusBadge status={row.status} /></td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Panel>
        </>
      ) : null}
    </div>
  );
}
