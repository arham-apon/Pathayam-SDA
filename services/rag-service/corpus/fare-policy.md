# Fare Policy

All fares on Pathayam are quoted and charged in Bangladeshi Taka (BDT). Every amount is
rounded to two decimal places.

## The fare formula

A completed trip is charged as:

```
fare = base fare + (per-km rate x distance in km) + (per-minute rate x duration in minutes)
```

The result is then multiplied by the surge multiplier, and finally raised to the minimum
fare if it falls below it. A trip is never charged less than the minimum fare for its
vehicle type.

## Vehicle types and rates

The default vehicle type is CAR. Its rates are the platform defaults: base fare BDT 50.00,
BDT 22.00 per kilometre, BDT 2.00 per minute, minimum fare BDT 80.00, cancellation fee
BDT 30.00.

| Vehicle type | Base fare | Per km | Per minute | Minimum fare | Cancellation fee |
|---|---|---|---|---|---|
| BIKE | BDT 30.00 | BDT 12.00 | BDT 1.00 | BDT 50.00 | BDT 20.00 |
| CNG | BDT 40.00 | BDT 16.00 | BDT 1.50 | BDT 60.00 | BDT 25.00 |
| CAR | BDT 50.00 | BDT 22.00 | BDT 2.00 | BDT 80.00 | BDT 30.00 |
| PREMIUM | BDT 90.00 | BDT 35.00 | BDT 3.00 | BDT 150.00 | BDT 50.00 |

BIKE carries one passenger. CNG is a three-wheeler carrying up to three. CAR carries up to
four. PREMIUM is a larger, newer, air-conditioned car with a driver rated 4.7 or above.

### Worked example — a CAR trip

A 6.4 km trip taking 22 minutes by CAR:

```
50.00 + (22.00 x 6.4) + (2.00 x 22)
= 50.00 + 140.80 + 44.00
= BDT 234.80
```

That is above the CAR minimum of BDT 80.00, so the rider is charged BDT 234.80.

### Worked example — the minimum fare

A 0.9 km trip taking 5 minutes by CAR:

```
50.00 + (22.00 x 0.9) + (2.00 x 5)
= 50.00 + 19.80 + 10.00
= BDT 79.80
```

That is below the CAR minimum of BDT 80.00, so the rider is charged BDT 80.00.

## Surge pricing

When an area has more ride requests than available drivers, a surge multiplier is applied to
the computed fare before the minimum-fare floor is checked. It is never below 1.0 or above
2.0, and it is shown on the estimate before the rider confirms. Surge is never applied
retroactively to a trip already requested.

## Estimated fare versus final fare

The estimate uses the straight-line distance and an assumed average speed. The final fare
uses the distance and duration the trip actually took, so the two differ when traffic is
heavy, when the route is longer than the straight line, or when the rider changes the
destination mid-trip. A final fare more than 25 percent above the estimate is flagged for
review and the rider is notified. Fares can be disputed within seven days.

## Rounding

Intermediate values are kept at full precision and only the final fare is rounded, to two
decimal places, half away from zero. Fares travel as strings so no precision is lost between
the server and the app.

## What is not charged

Waiting time before the driver arrives is not charged. Tolls and parking are the driver's
cost. There is no booking fee, service fee or card-processing fee.
