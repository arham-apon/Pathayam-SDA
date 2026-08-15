"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";

import { getSession, type Session } from "@/lib/auth";

/** Redirects to /login when there is no stored session. */
export function useRequireSession(): Session | null {
  const router = useRouter();
  const [session, setSession] = useState<Session | null>(null);

  useEffect(() => {
    const current = getSession();
    if (!current) router.replace("/login");
    else setSession(current);
  }, [router]);

  return session;
}
