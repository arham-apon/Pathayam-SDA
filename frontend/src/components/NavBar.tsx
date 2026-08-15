"use client";

import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";

import { api } from "@/lib/api";
import { clearTokens, getSession } from "@/lib/auth";

const LINKS = [
  { href: "/rider", label: "Ride" },
  { href: "/rider/trips", label: "My trips" },
  { href: "/driver", label: "Drive" },
  { href: "/driver/earnings", label: "Earnings" },
  { href: "/notifications", label: "Notifications" },
];

export function NavBar() {
  const pathname = usePathname();
  const router = useRouter();
  const session = getSession();

  if (pathname === "/login" || pathname === "/register") return null;

  return (
    <header className="border-b border-slate-200 bg-white">
      <nav aria-label="Main" className="mx-auto flex max-w-5xl flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3">
        <Link href="/rider" className="text-lg font-semibold text-brand">
          Pathayam
        </Link>
        <ul className="flex flex-1 flex-wrap gap-x-4 gap-y-1 text-sm">
          {LINKS.map((link) => (
            <li key={link.href}>
              <Link
                href={link.href}
                aria-current={pathname === link.href ? "page" : undefined}
                className={pathname === link.href ? "font-semibold text-brand" : "text-slate-600 hover:text-slate-900"}
              >
                {link.label}
              </Link>
            </li>
          ))}
        </ul>
        {session ? (
          <button
            type="button"
            className="text-sm text-slate-600 hover:text-slate-900"
            onClick={() => {
              api.logout();
              clearTokens();
              router.replace("/login");
            }}
          >
            Sign out
          </button>
        ) : (
          <Link href="/login" className="text-sm text-slate-600 hover:text-slate-900">
            Sign in
          </Link>
        )}
      </nav>
    </header>
  );
}
