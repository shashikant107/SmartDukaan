# Smart Dukaan online ordering (Cloudflare)

## Current API foundation

This Worker serves a shop-specific pickup storefront and JSON APIs. It uses D1 binding **DB** and verifies Firebase ID-token signatures against Google's Secure Token certificates. It does not expose Firebase backup documents or purchase prices.

## D1 setup

1. Open Cloudflare Dashboard → Workers & Pages → D1 → `smart-dukaan-db` → Console.
2. Run the complete contents of `schema-orders.sql`.
3. In the Worker `smart-dukaan-orders`, confirm D1 binding variable name is exactly `DB` and points to `smart-dukaan-db`.

## Worker settings

Add this Worker variable (not a secret): `FIREBASE_PROJECT_ID=smart-dukaan-406c7`.

Deploy `worker.js` as the Worker entrypoint. After deployment, `GET /health` should return JSON with `ok: true`.

## Routes

- `GET /shop/{firebase-uid}` — customer pickup storefront.
- `GET /api/shop/{firebase-uid}` — public customer-safe catalog.
- `POST /api/shop/{firebase-uid}/orders` — create a pending pickup order.
- `GET /api/shop/{firebase-uid}/orders/{order-id}?phone={customer-phone}` — verify order ID and phone, then return customer-safe status details.
- `POST /api/owner/catalog` — authenticated owner catalog publish.
- `GET /api/owner/orders` — authenticated shopkeeper order list.
- `PATCH /api/owner/orders/{order-id}` — authenticated status transition.

Payment is collected at the shop (Cash or UPI); there is no online payment gateway.

## Important integration status

This is the backend/storefront foundation. Android publishing, Orders UI, and end-to-end stock reconciliation must be completed and tested before customer ordering is announced as ready. Do not share a shop URL until an owner catalog has been published and the complete Android workflow is verified.
