/**
 * Paid cloud sync — see ../SETUP.md "Paid cloud sync".
 *
 * Two HTTPS endpoints (plain `onRequest`, not Firebase Callable Functions — one request shape
 * works identically from every KMP client target instead of reimplementing the callable wire
 * format per platform):
 *
 *  - createCheckoutLink: an authenticated account asks for a PayMongo checkout URL.
 *  - paymongoWebhook: PayMongo tells us a payment was completed; we mark the account entitled.
 *
 * IMPORTANT: this was written against PayMongo's documented Links API and webhook shape without
 * a live sandbox test (no PayMongo account exists yet for this project). Before going live,
 * verify the field names marked below — `remarks`/`reference_number`, the `link.payment.paid`
 * event name, and the webhook payload path — against PayMongo's current API reference, and adjust
 * if they've drifted. The webhook handler logs the raw event on anything unexpected so a first
 * real payment is easy to debug.
 */

import * as crypto from "crypto";
import * as admin from "firebase-admin";
import { defineSecret } from "firebase-functions/params";
import { onRequest } from "firebase-functions/v2/https";
import * as logger from "firebase-functions/logger";

admin.initializeApp();

// Same region BillingCheckoutClient.kt assumes when building the functions base URL
// (`https://us-central1-<project-id>.cloudfunctions.net`) — keep these in sync.
const REGION = "us-central1";

const PAYMONGO_SECRET_KEY = defineSecret("PAYMONGO_SECRET_KEY");
const PAYMONGO_WEBHOOK_SECRET = defineSecret("PAYMONGO_WEBHOOK_SECRET");

const BILLING_PLAN = "lifetime";

function billingDoc(uid: string) {
  return admin.firestore().doc(`users/${uid}/settings/billing`);
}

function referenceDoc(referenceNumber: string) {
  return admin.firestore().doc(`paymentReferences/${referenceNumber}`);
}

/**
 * Starts a PayMongo checkout for the signed-in account's one-time cloud-sync purchase.
 * Requires `Authorization: Bearer <Firebase ID token>`. Returns `{ checkoutUrl }`.
 */
export const createCheckoutLink = onRequest(
  { region: REGION, secrets: [PAYMONGO_SECRET_KEY], cors: true },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ error: "Method not allowed" });
      return;
    }

    const authHeader = req.get("Authorization") ?? "";
    const token = authHeader.startsWith("Bearer ") ? authHeader.slice("Bearer ".length) : null;
    if (!token) {
      res.status(401).json({ error: "Missing bearer token" });
      return;
    }

    let uid: string;
    try {
      uid = (await admin.auth().verifyIdToken(token)).uid;
    } catch (e) {
      logger.warn("createCheckoutLink: invalid ID token", e);
      res.status(401).json({ error: "Invalid token" });
      return;
    }

    const existing = await billingDoc(uid).get();
    if (existing.data()?.active === true) {
      res.status(409).json({ error: "Already paid" });
      return;
    }

    const amountPhp = Number(process.env.BILLING_PRICE_PHP ?? "499");
    const amountCentavos = Math.round(amountPhp * 100);
    // Our own id for this attempt — lets the webhook resolve "who paid" without trusting
    // anything client-supplied; written before calling PayMongo so the webhook can never race it.
    const referenceNumber = `treasurer_${uid}_${Date.now()}`;
    await referenceDoc(referenceNumber).set({
      uid,
      amount: amountCentavos,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    });

    try {
      const response = await fetch("https://api.paymongo.com/v1/links", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          // PayMongo uses HTTP Basic auth with the secret key as the username, no password.
          Authorization: "Basic " + Buffer.from(`${PAYMONGO_SECRET_KEY.value()}:`).toString("base64"),
        },
        body: JSON.stringify({
          data: {
            attributes: {
              amount: amountCentavos,
              currency: "PHP",
              description: "Treasurer — cloud sync (lifetime)",
              // Verify this field name against PayMongo's current Links API before going live —
              // it needs to be whatever free-text field PayMongo echoes back on the link resource
              // and includes in the link.payment.paid webhook payload.
              remarks: referenceNumber,
            },
          },
        }),
      });

      if (!response.ok) {
        const body = await response.text();
        logger.error("createCheckoutLink: PayMongo rejected the link request", { status: response.status, body });
        res.status(502).json({ error: "Payment provider error" });
        return;
      }

      const json = (await response.json()) as { data?: { attributes?: { checkout_url?: string } } };
      const checkoutUrl = json.data?.attributes?.checkout_url;
      if (!checkoutUrl) {
        logger.error("createCheckoutLink: no checkout_url in PayMongo response", json);
        res.status(502).json({ error: "Payment provider error" });
        return;
      }

      res.json({ checkoutUrl });
    } catch (e) {
      logger.error("createCheckoutLink: request to PayMongo failed", e);
      res.status(502).json({ error: "Couldn't reach the payment provider" });
    }
  },
);

/** PayMongo's payment-completed webhook. Flips the paying account's billing doc to active. */
export const paymongoWebhook = onRequest(
  { region: REGION, secrets: [PAYMONGO_WEBHOOK_SECRET] },
  async (req, res) => {
    const rawBody = (req as unknown as { rawBody?: Buffer }).rawBody;
    const signatureHeader = req.get("Paymongo-Signature") ?? "";
    if (!rawBody || !verifyPaymongoSignature(rawBody, signatureHeader, PAYMONGO_WEBHOOK_SECRET.value())) {
      logger.warn("paymongoWebhook: signature verification failed");
      res.status(401).send("Invalid signature");
      return;
    }

    // eslint-disable-next-line @typescript-eslint/no-explicit-any
    const event = req.body as any;
    const eventType = event?.data?.attributes?.type;

    // Confirm this is still the right event name for a completed Payment Link purchase in
    // PayMongo's current docs — logged either way so a first real webhook is easy to inspect.
    if (eventType !== "link.payment.paid") {
      logger.info("paymongoWebhook: ignoring event", { eventType });
      res.status(200).send("ignored");
      return;
    }

    const linkAttributes = event?.data?.attributes?.data?.attributes;
    const referenceNumber: string | undefined = linkAttributes?.reference_number ?? linkAttributes?.remarks;
    const paymentId: string | undefined = event?.data?.id;
    const amount: number | undefined = linkAttributes?.amount;
    const currency: string | undefined = linkAttributes?.currency;

    if (!referenceNumber) {
      logger.error("paymongoWebhook: no reference number in payload", event);
      // 200 (not retried): a missing field won't fix itself on redelivery.
      res.status(200).send("no reference");
      return;
    }

    const reference = await referenceDoc(referenceNumber).get();
    const uid: string | undefined = reference.data()?.uid;
    if (!uid) {
      logger.error("paymongoWebhook: unknown reference number", { referenceNumber });
      res.status(200).send("unknown reference");
      return;
    }

    await billingDoc(uid).set({
      active: true,
      plan: BILLING_PLAN,
      amount: amount ?? null,
      currency: currency ?? "PHP",
      paymentId: paymentId ?? null,
      referenceNumber,
      paidAt: Date.now(),
    });

    logger.info("paymongoWebhook: activated billing", { uid, referenceNumber });
    res.status(200).send("ok");
  },
);

/**
 * PayMongo signs webhooks as `t=<unix-seconds>,te=<test-mode hex signature>,li=<live-mode hex
 * signature>` in the `Paymongo-Signature` header, over `"<t>.<raw body>"` with HMAC-SHA256.
 */
function verifyPaymongoSignature(rawBody: Buffer, header: string, secret: string): boolean {
  const parts = Object.fromEntries(
    header
      .split(",")
      .map((part) => part.split("=") as [string, string])
      .filter(([key, value]) => key && value),
  );
  const timestamp = parts["t"];
  const signature = parts["li"] ?? parts["te"];
  if (!timestamp || !signature) return false;

  const expected = crypto
    .createHmac("sha256", secret)
    .update(`${timestamp}.${rawBody.toString()}`)
    .digest("hex");

  try {
    return crypto.timingSafeEqual(Buffer.from(expected), Buffer.from(signature));
  } catch {
    return false; // different lengths -> definitely not equal
  }
}
