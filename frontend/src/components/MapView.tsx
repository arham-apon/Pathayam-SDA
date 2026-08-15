"use client";

import "leaflet/dist/leaflet.css";

import L from "leaflet";
import { MapContainer, Marker, Polyline, TileLayer, useMap, useMapEvents } from "react-leaflet";
import { useEffect } from "react";

export type Point = { lat: number; lng: number };

export const DHAKA: Point = { lat: 23.7808, lng: 90.4074 };

/** A div icon rather than the default PNG, so no marker assets need bundling. */
function pin(color: string, label: string) {
  return L.divIcon({
    className: "",
    html: `<span aria-hidden="true" style="display:flex;align-items:center;justify-content:center;width:1.5rem;height:1.5rem;border-radius:9999px;background:${color};color:#fff;font-size:0.7rem;font-weight:700;box-shadow:0 1px 4px rgba(0,0,0,.4)">${label}</span>`,
    iconSize: [24, 24],
    iconAnchor: [12, 12],
  });
}

function ClickCapture({ onPick }: { onPick?: (point: Point) => void }) {
  useMapEvents({
    click(event) {
      onPick?.({ lat: event.latlng.lat, lng: event.latlng.lng });
    },
  });
  return null;
}

function Recentre({ point }: { point: Point | null }) {
  const map = useMap();
  useEffect(() => {
    if (point) map.setView([point.lat, point.lng], map.getZoom(), { animate: true });
  }, [map, point]);
  return null;
}

export type MapViewProps = {
  pickup?: Point | null;
  dropoff?: Point | null;
  driver?: Point | null;
  onPick?: (point: Point) => void;
  height?: string;
};

export default function MapView({ pickup, dropoff, driver, onPick, height = "18rem" }: MapViewProps) {
  const centre = driver ?? pickup ?? DHAKA;
  return (
    <div style={{ height }} className="overflow-hidden rounded-xl border border-slate-200">
      <MapContainer center={[centre.lat, centre.lng]} zoom={13} style={{ height: "100%", width: "100%" }}>
        {/* OpenStreetMap tiles — no API key. */}
        <TileLayer
          attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
          url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
        />
        <ClickCapture onPick={onPick} />
        <Recentre point={driver ?? null} />
        {pickup ? <Marker position={[pickup.lat, pickup.lng]} icon={pin("#0f766e", "A")} /> : null}
        {dropoff ? <Marker position={[dropoff.lat, dropoff.lng]} icon={pin("#b91c1c", "B")} /> : null}
        {driver ? <Marker position={[driver.lat, driver.lng]} icon={pin("#1d4ed8", "D")} /> : null}
        {pickup && dropoff ? (
          <Polyline positions={[[pickup.lat, pickup.lng], [dropoff.lat, dropoff.lng]]} pathOptions={{ color: "#0f766e", dashArray: "6 6" }} />
        ) : null}
      </MapContainer>
    </div>
  );
}
