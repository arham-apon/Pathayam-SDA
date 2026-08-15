"use client";

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";

import { ApiError } from "@/lib/api";
import { onSessionExpired } from "@/lib/auth";

export function Providers({ children }: { children: React.ReactNode }) {
  const router = useRouter();
  const [queryClient] = useState(
    () =>
      new QueryClient({
        defaultOptions: {
          queries: {
            staleTime: 10_000,
            retry: (failureCount, error) =>
              // Retrying a 4xx just repeats the same refusal; only transient failures
              // are worth another attempt.
              !(error instanceof ApiError && error.status < 500) && failureCount < 2,
          },
        },
      }),
  );

  useEffect(() => {
    // api.ts never imports the router; it calls back here instead.
    onSessionExpired(() => router.replace("/login"));
    return () => onSessionExpired(null);
  }, [router]);

  return <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>;
}
