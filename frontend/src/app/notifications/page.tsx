"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import { EmptyState, ErrorState, Panel, Skeleton } from "@/components/states";
import { useRequireSession } from "@/components/useSession";
import { api } from "@/lib/api";
import { formatDateTime } from "@/lib/money";
import { notification, page } from "@/lib/schemas";

const notificationPage = page(notification);

export default function NotificationsPage() {
  const session = useRequireSession();
  const queryClient = useQueryClient();
  const [unreadOnly, setUnreadOnly] = useState(false);

  const items = useQuery({
    queryKey: ["notifications", session?.userId, unreadOnly],
    enabled: Boolean(session),
    queryFn: () => api.get(`/notifications?unreadOnly=${unreadOnly}&page=0&size=20`, notificationPage),
  });

  const markRead = useMutation({
    mutationFn: (id: string) => api.post(`/notifications/${id}/read`, {}),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["notifications"] }),
  });

  const unread = (items.data?.content ?? []).filter((item) => !item.read).length;

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center gap-3">
        <h1 className="text-2xl font-semibold">Notifications</h1>
        {unread > 0 ? (
          <span className="rounded-full bg-brand px-2 py-0.5 text-xs font-semibold text-white">
            {unread} unread
          </span>
        ) : null}
        <label className="ml-auto flex items-center gap-2 text-sm">
          <input type="checkbox" checked={unreadOnly} onChange={(event) => setUnreadOnly(event.target.checked)} />
          Unread only
        </label>
      </div>

      <Panel title="Recent">
        {items.isPending ? <Skeleton rows={3} /> : null}
        {items.isError ? <ErrorState error={items.error} onRetry={() => void items.refetch()} /> : null}
        {items.data && items.data.content.length === 0 ? (
          <EmptyState title="Nothing here" hint="Trip and payment updates will show up on this page." />
        ) : null}
        <ul className="divide-y divide-slate-100">
          {(items.data?.content ?? []).map((item) => (
            <li key={item.notificationId} className="flex items-start gap-3 py-3">
              <span
                aria-hidden="true"
                className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${item.read ? "bg-slate-300" : "bg-brand"}`}
              />
              <div className="flex-1">
                <p className="font-medium text-slate-900">{item.title}</p>
                <p className="text-sm text-slate-600">{item.body}</p>
                <p className="text-xs text-slate-400">{formatDateTime(item.createdAt)}</p>
              </div>
              {!item.read ? (
                <button
                  type="button"
                  className="btn-secondary text-xs"
                  onClick={() => markRead.mutate(item.notificationId)}
                >
                  Mark read
                </button>
              ) : null}
            </li>
          ))}
        </ul>
      </Panel>
    </div>
  );
}
