"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { z } from "zod";

import { describeError } from "@/components/states";
import { api } from "@/lib/api";

const registered = z.object({ userId: z.string(), email: z.string().nullable(), roles: z.array(z.string()) });

export default function RegisterPage() {
  const router = useRouter();
  const [form, setForm] = useState({ fullName: "", email: "", phone: "", password: "", role: "RIDER" });
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  function update(field: keyof typeof form) {
    return (event: React.ChangeEvent<HTMLInputElement | HTMLSelectElement>) =>
      setForm((current) => ({ ...current, [field]: event.target.value }));
  }

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      // The identity service takes `roles` as a non-empty list, not a single `role`.
      // The mock backend ignores the field entirely, so posting the form as-is worked
      // in development and 400s against the real gateway.
      const { role, ...rest } = form;
      await api.post("/auth/register", { ...rest, roles: [role] }, registered);
      router.replace("/login");
    } catch (caught) {
      setError(caught);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="mx-auto max-w-sm">
      <h1 className="mb-6 text-2xl font-semibold">Create an account</h1>
      <form onSubmit={submit} className="space-y-4">
        <div>
          <label className="label" htmlFor="fullName">
            Full name
          </label>
          <input id="fullName" required className="field" value={form.fullName} onChange={update("fullName")} />
        </div>
        <div>
          <label className="label" htmlFor="reg-email">
            Email
          </label>
          <input
            id="reg-email"
            type="email"
            required
            autoComplete="email"
            className="field"
            value={form.email}
            onChange={update("email")}
          />
        </div>
        <div>
          <label className="label" htmlFor="phone">
            Phone
          </label>
          <input id="phone" required className="field" value={form.phone} onChange={update("phone")} />
        </div>
        <div>
          <label className="label" htmlFor="reg-password">
            Password
          </label>
          <input
            id="reg-password"
            type="password"
            required
            minLength={8}
            autoComplete="new-password"
            className="field"
            value={form.password}
            onChange={update("password")}
          />
        </div>
        <div>
          <label className="label" htmlFor="role">
            I want to
          </label>
          <select id="role" className="field" value={form.role} onChange={update("role")}>
            <option value="RIDER">Take rides</option>
            <option value="DRIVER">Drive</option>
          </select>
        </div>
        {error ? (
          <p role="alert" className="text-sm text-red-700">
            {describeError(error)}
          </p>
        ) : null}
        <button type="submit" className="btn-primary w-full" disabled={busy}>
          {busy ? "Creating…" : "Create account"}
        </button>
      </form>
      <p className="mt-4 text-sm text-slate-600">
        Already registered?{" "}
        <Link href="/login" className="font-medium text-brand">
          Sign in
        </Link>
      </p>
    </div>
  );
}
