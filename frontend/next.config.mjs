/** @type {import('next').NextConfig} */
const nextConfig = {
  reactStrictMode: true,
  // Emits .next/standalone so the runtime image carries only the server and the
  // modules it actually imports, instead of the whole node_modules tree.
  output: "standalone",
};

export default nextConfig;
