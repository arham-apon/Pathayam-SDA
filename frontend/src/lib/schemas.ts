/**
 * Every API response is parsed through one of these.
 *
 * The point is the boundary: when the real backend differs from the mock during
 * integration week, the failure is a clear parse error naming the field, not
 * `undefined` five components deep.
 */
import { z } from "zod";

/** Money stays a string. The regex is what catches a service that starts sending a number. */
export const money = z
  .string({ invalid_type_error: "money must be a string, not a number" })
  .regex(/^-?\d+(\.\d{1,2})?$/, "money must look like \"244.60\"");

export const uuid = z.string().uuid();
export const isoDateTime = z.string().datetime({ offset: true });

export const tripStatus = z.enum([
  "PENDING", "MATCHED", "ARRIVED", "DRIVER_ARRIVED", "ONGOING",
  "COMPLETED", "PAID", "PAYMENT_FAILED", "CANCELLED_BY_RIDER", "CANCELLED_BY_DRIVER",
]);

export const vehicleType = z.enum(["BIKE", "CNG", "CAR", "PREMIUM"]);

export const loginResponse = z.object({
  accessToken: z.string().min(1),
  refreshToken: z.string().min(1),
  tokenType: z.string(),
  expiresIn: z.number(),
  userId: uuid,
  roles: z.array(z.string()),
});

export const riderProfile = z.object({
  riderId: uuid,
  fullName: z.string(),
  email: z.string(),
  phone: z.string(),
  rating: money,
  totalTrips: z.number(),
  status: z.string(),
});

export const driverProfile = z.object({
  driverId: uuid,
  fullName: z.string(),
  email: z.string(),
  phone: z.string(),
  rating: money,
  status: z.enum(["AVAILABLE", "BUSY", "OFFLINE"]),
  verificationStatus: z.string(),
  vehicle: z.object({ vehicleType, licensePlate: z.string() }),
});

export const fareEstimate = z.object({
  distanceKm: z.number(),
  estimatedDurationMinutes: z.number(),
  estimatedFare: money,
  currency: z.string(),
  surgeMultiplier: z.string(),
  vehicleType,
});

export const driverLocation = z.object({
  latitude: z.number(),
  longitude: z.number(),
  heading: z.number().optional(),
  recordedAt: z.string().optional(),
});

export const trip = z.object({
  tripId: uuid,
  rideRequestId: uuid.nullable().optional(),
  riderId: uuid,
  driverId: uuid.nullable(),
  status: tripStatus,
  vehicleType,
  pickupAddress: z.string(),
  pickupLatitude: z.number(),
  pickupLongitude: z.number(),
  dropoffAddress: z.string(),
  dropoffLatitude: z.number(),
  dropoffLongitude: z.number(),
  distanceKm: z.number(),
  durationMinutes: z.number(),
  currency: z.string(),
  fare: money.nullable(),
  estimatedFare: money,
  requestedAt: z.string(),
  acceptedAt: z.string().nullable(),
  arrivedAt: z.string().nullable(),
  startedAt: z.string().nullable(),
  completedAt: z.string().nullable(),
  cancelledAt: z.string().nullable(),
  riderRating: z.number().nullable(),
  driverRating: z.number().nullable(),
  driverLocation: driverLocation.nullish(),
});

export const rideRequest = z.object({
  rideRequestId: uuid,
  riderId: uuid,
  status: z.string(),
  vehicleType,
  pickupAddress: z.string(),
  dropoffAddress: z.string(),
  pickupLatitude: z.number(),
  pickupLongitude: z.number(),
  dropoffLatitude: z.number(),
  dropoffLongitude: z.number(),
  distanceKm: z.number(),
  estimatedFare: money,
  currency: z.string(),
  requestedAt: z.string(),
  tripId: uuid.nullable(),
});

export const offer = z.object({
  offerId: uuid,
  rideRequestId: uuid,
  driverId: uuid,
  riderId: uuid,
  vehicleType,
  pickupAddress: z.string(),
  dropoffAddress: z.string(),
  distanceKm: z.number(),
  estimatedFare: money,
  currency: z.string(),
  expiresAt: z.string(),
  expiresInSeconds: z.number(),
});

export const earnings = z.object({
  driverId: uuid,
  from: z.string().nullable(),
  to: z.string().nullable(),
  tripCount: z.number(),
  grossEarnings: money,
  platformCommission: money,
  netEarnings: money,
  currency: z.string(),
  trips: z.array(trip),
});

export const notification = z.object({
  notificationId: uuid,
  userId: uuid,
  type: z.string(),
  title: z.string(),
  body: z.string(),
  read: z.boolean(),
  createdAt: z.string(),
});

export const citation = z.object({
  index: z.number(),
  title: z.string(),
  headingPath: z.string(),
  source: z.string(),
  snippet: z.string(),
  vectorRank: z.number().nullable(),
  keywordRank: z.number().nullable(),
  fusedScore: z.number(),
});

export const chatResponse = z.object({
  conversationId: uuid,
  messageId: uuid,
  answer: z.string(),
  citations: z.array(citation),
  toolCalls: z.array(z.object({ name: z.string(), durationMs: z.number(), ok: z.boolean() })),
  usage: z.object({
    inputTokens: z.number(),
    outputTokens: z.number(),
    cacheReadInputTokens: z.number(),
    latencyMs: z.number(),
  }),
  stopReason: z.string(),
});

export const errorEnvelope = z.object({
  timestamp: z.string(),
  status: z.number(),
  error: z.string(),
  message: z.string(),
  path: z.string(),
  correlationId: z.string(),
});

/** Spring-style page wrapper — the shape every paginated endpoint returns. */
export function page<T extends z.ZodTypeAny>(item: T) {
  return z.object({
    content: z.array(item),
    page: z.number(),
    size: z.number(),
    totalElements: z.number(),
    totalPages: z.number(),
  });
}

export type Trip = z.infer<typeof trip>;
export type Offer = z.infer<typeof offer>;
export type Citation = z.infer<typeof citation>;
export type FareEstimate = z.infer<typeof fareEstimate>;
export type RiderProfile = z.infer<typeof riderProfile>;
export type DriverProfile = z.infer<typeof driverProfile>;
export type Earnings = z.infer<typeof earnings>;
export type NotificationItem = z.infer<typeof notification>;
export type VehicleType = z.infer<typeof vehicleType>;
