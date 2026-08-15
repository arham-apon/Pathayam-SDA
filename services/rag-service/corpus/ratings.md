# Ratings

## When a rating can be given

A trip can be rated only after it reaches COMPLETED or PAID. A trip that was cancelled by
either party cannot be rated, and neither can a trip that is still ongoing.

The prompt appears as soon as the trip completes, and the trip stays rateable from ride
history for thirty days. After thirty days it can no longer be rated.

## One rating per direction

Each trip carries at most two ratings: one from the rider about the driver, and one from the
driver about the rider. Neither party is required to rate, and one party rating does not
oblige the other.

## Ratings are immutable

Once submitted, a rating cannot be changed or withdrawn. Submitting a second rating for the
same trip in the same direction is rejected. This is deliberate: a rating that can be
revised after seeing the other party's rating is not an honest signal.

A rating given in error can be reported to support, who can void it. A voided rating is
removed from the average rather than replaced.

## The scale

Ratings are whole numbers from 1 to 5, with an optional comment of up to 500 characters.
Comments are visible to the platform and the safety team, never to the rated party, so
feedback is not a channel for arguments between rider and driver.

## How averages are computed

A displayed rating is the arithmetic mean of that account's most recent 100 ratings, rounded
to two decimal places. Only rated trips count; unrated trips have no effect either way.

Using the most recent 100 rather than the whole history means a driver who improves is not
held to their first month forever, and one who declines cannot hide behind a long record.

An account with fewer than five ratings shows "New" rather than an average.

## Effect of a low rating

A driver below 4.0 is contacted and offered guidance. Below 3.5 the account is suspended
from offers pending review. A rating is never the sole basis for permanent removal; a human
reads the trip history and any reports first.

Riders are rated too, and a rider with a low average may wait longer to be matched, because
drivers see it on the offer.
