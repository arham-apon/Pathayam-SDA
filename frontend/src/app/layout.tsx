import type { Metadata, Viewport } from "next";

import { ChatWidget } from "@/components/ChatWidget";
import { NavBar } from "@/components/NavBar";
import { Providers } from "@/components/Providers";

import "./globals.css";

export const metadata: Metadata = {
  title: "Pathayam",
  description: "Ride-sharing in Dhaka",
  icons: { icon: "/favicon.svg" },
};

// Mobile-first: the demo runs on a projector at an awkward aspect ratio, and a layout
// that only works at 1920px looks bad there.
export const viewport: Viewport = { width: "device-width", initialScale: 1 };

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en">
      <body className="min-h-screen">
        <Providers>
          <NavBar />
          <main className="mx-auto w-full max-w-5xl px-4 py-6">{children}</main>
          <ChatWidget />
        </Providers>
      </body>
    </html>
  );
}
