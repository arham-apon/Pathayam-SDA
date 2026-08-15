"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { z } from "zod";

import { OfferCard } from "@/components/OfferCard";
import { EmptyState, ErrorState, Panel, Skeleton } from "@/components/states";
import { useRequireSession } from "@/components/useSession";
import { api } from "@/lib/api";
import { driverProfile, offer } from "@/lib/schemas";

const offers = z.array(offer);
const accepted = z.object({ tripId: z.string(), rideRequestId: z.string(), acceptedAt: z.string() });

export default function DriverPage() {
  const session = useRequireSession();
  const router = useRouter();
  const queryClient = useQueryClient();
  const [dismissed, setDismissed] = useState<string[]>([]);

  const profile = useQuery({
    queryKey: ["driver", session?.userId],
    enabled: Boolean(session),
    queryFn: () => api.get("/drivers/me", driverProfile),
  });

  const available = profile.data?.status === "AVAILABLE";

  const myOffers = useQuery({
    queryKey: ["offers", session?.userId],
    enabled: Boolean(session) && available,
    // Offers expire in fifteen seconds, so a slow poll would miss most of them.
    refetchInterval: 4000,
    queryFn: () => api.get("/matching/offers/mine", offers),
  });

  const setStatus = useMutation({
    mutationFn: (status: string) => api.patch("/drivers/me/status", { status }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["driver"] }),
  });

  const accept = useMutation({
    mutationFn: (offerId: string) => api.post(`/matching/offers/${offerId}/accept`, {}, accepted),
    onSuccess: (result) => router.push(`/driver/trip/${result.tripId}`),
  });

  const reject = useMutation({
    mutationFn: (offerId: string) => api.post(`/matching/offers/${offerId}/reject`, {}),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["offers"] }),
  });

  if (!session || profile.isPending) return <Skeleton rows={4} />;
  if (profile.isError) return <ErrorState error={profile.error} onRetry={() => void profile.refetch()} />;

  const live = (myOffers.data ?? []).filter((item) => !dismissed.includes(item.offerId));

  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold">Driving</h1>

      <Panel title="Availability">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="text-sm text-slate-600">
            <p className="font-medium text-slate-900">{profile.data.fullName}</p>
            <p>
              {profile.data.vehicle.vehicleType} · {profile.data.vehicle.licensePlate} ·{" "}
              {profile.data.rating}★ · {profile.data.verificationStatus}
            </p>
          </div>
          <button
            type="button"
            role="switch"
            aria-checked={available}
            disabled={setStatus.isPending || profile.data.status === "BUSY"}
            onClick={() => setStatus.mutate(available ? "OFFLINE" : "AVAILABLE")}
            className={available ? "btn-primary" : "btn-secondary"}
          >
            {available ? "Available" : profile.data.status === "BUSY" ? "On a trip" : "Offline"}
          </button>
        </div>
      </Panel>

      <Panel title="Incoming offers">
        {!available ? (
          <EmptyState title="You are offline" hint="Go available to start receiving ride offers." />
        ) : myOffers.isPending ? (
          <Skeleton rows={2} />
        ) : myOffers.isError ? (
          <ErrorState error={myOffers.error} onRetry={() => void myOffers.refetch()} />
        ) : live.length === 0 ? (
          <EmptyState title="No offers right now" hint="Offers appear here as riders request trips nearby." />
        ) : (
          <div className="space-y-3">
            {live.map((item) => (
              <OfferCard
                key={item.offerId}
                offer={item}
                pending={accept.isPending || reject.isPending}
                error={accept.variables === item.offerId ? accept.error : undefined}
                onAccept={(offerId) => accept.mutate(offerId)}
                onReject={(offerId) => {
                  setDismissed((current) => [...current, offerId]);
                  reject.mutate(offerId);
                }}
                onExpire={(offerId) => setDismissed((current) => (current.includes(offerId) ? current : [...current, offerId]))}
              />
            ))}
          </div>
        )}
      </Panel>
    </div>
  );
}
