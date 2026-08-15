/**
 * Money is a string end to end.
 *
 * The server sends `"244.60"`. Parsing that into a JS float and serialising it back
 * produces `244.6000000000001` in an outgoing body, so the parsed number never leaves
 * this module — it exists only long enough to be formatted for display.
 */

const formatter = new Intl.NumberFormat("en-BD", {
  style: "currency",
  currency: "BDT",
  // `code` keeps the output as "BDT 244.60" rather than a symbol that varies by
  // platform ICU build.
  currencyDisplay: "code",
  minimumFractionDigits: 2,
  maximumFractionDigits: 2,
});

/** `"244.60"` -> `"BDT 244.60"`. Never returns the parsed number. */
export function formatMoney(amount: string | null | undefined): string {
  if (amount === null || amount === undefined || amount === "") return "—";
  const parsed = Number(amount);
  if (!Number.isFinite(parsed)) return amount;
  // Intl separates the code with a non-breaking space; normalise it so the DOM text
  // matches what a reader (and a test) would type.
  return formatter.format(parsed).replace(/ /g, " ");
}

/** Sum a list of money strings without ever holding a float in application state. */
export function sumMoney(amounts: readonly string[]): string {
  const paisa = amounts.reduce((total, amount) => total + Math.round(Number(amount) * 100), 0);
  return (paisa / 100).toFixed(2);
}

export function formatDistance(km: number | null | undefined): string {
  return km === null || km === undefined ? "—" : `${km.toFixed(1)} km`;
}

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return "—";
  const at = new Date(iso);
  return Number.isNaN(at.getTime())
    ? "—"
    : at.toLocaleString("en-GB", { dateStyle: "medium", timeStyle: "short" });
}
