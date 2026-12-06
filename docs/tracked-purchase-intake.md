# Tracked supplier receipts

A warehouse must be registered and active before it can receive a lot- or serial-tracked product.
Register the identity under the specific product in Inventory before opening the shipment. Choose
**Record shipment** in the purchase order and assign one or more registered identities to each
tracked product line. Quantities must exactly equal the total received for the line. A serial
always carries one unit and cannot simultaneously exist in two warehouses. A lot can carry
multiple units. An untracked line still accepts the legacy product-and-quantity payload.

`POST /api/purchases/{id}/receipts` line example:

```json
{
  "productId": 42,
  "quantity": 3,
  "allocations": [
    {"identityId": 7, "quantity": 1},
    {"identityId": 8, "quantity": 2}
  ]
}
```

The unchanged legacy **Receive remaining stock** action cannot receive tracked lines without identity
allocations. Receipt reference replays must have the same purchase order and identical line/identity
quantities; list order does not matter. A conflict or ledger reconciliation failure rolls back every
line and its trace record. The receipt response retains the original quantity movement pointer (the
first movement for multi-identity lines) and lists exact identity/quantity/movement links in
`allocations`. V20 adds the linked immutable allocation records without inventing them for legacy receipts.

Tracked supplier returns are not supported through the existing product-only return form or API. The
ordinary stock ledger rejects unallocated removals from tracked products even if invoked outside the UI.
Purchases that need a tracked return must wait for a workflow that can bind the returned identity to its
original receipt allocation. Receipts do not initiate payments or supplier settlement.
