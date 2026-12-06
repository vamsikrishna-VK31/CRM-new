#!/usr/bin/env bash
# Rehearse a PostgreSQL backup and restore using synthetic data only.
set -euo pipefail
umask 077

usage() {
  echo 'Usage: verify-postgres-restore.sh [--dry-run] PORT SOURCE_DB TARGET_DB USER'
  echo 'Both DB names must start crm_rehearsal_; connection is IPv4 loopback only.'
  echo 'For execution, set CRM_REHEARSAL_PGPASS to an absolute, mode-0600 password file.'
}
die() { printf '%s\n' "$*" >&2; exit 1; }

dry_run=false
if [[ ${1:-} == --dry-run ]]; then dry_run=true; shift; fi
if [[ ${1:-} == --help && $# == 1 ]]; then usage; exit 0; fi
[[ $# == 4 ]] || { usage >&2; exit 2; }
port=$1 source=$2 target=$3 db_user=$4
[[ $port =~ ^[1-9][0-9]{0,4}$ ]] && (( port <= 65535 )) ||
  die 'Invalid port.'
for db in "$source" "$target"; do
  [[ $db =~ ^crm_rehearsal_[a-z0-9_]{1,45}$ ]] ||
    die 'Source and target must be explicitly named rehearsal databases.'
done
[[ $source != "$target" ]] || die 'Refusing to use the source database as target.'
[[ $db_user =~ ^[a-z_][a-z0-9_]{0,62}$ ]] || die 'Invalid rehearsal database user.'
if "$dry_run"; then
  printf 'DRY RUN: local-only 127.0.0.1:%s, %s -> %s, role %s. No database connections or writes.\n' \
    "$port" "$source" "$target" "$db_user"
  exit 0
fi

for tool in psql pg_dump pg_restore; do
  command -v "$tool" >/dev/null || die "Missing PostgreSQL client tool: $tool"
done
passfile=${CRM_REHEARSAL_PGPASS:-}
[[ $passfile == /* && -f $passfile && ! -L $passfile && -O $passfile ]] ||
  die 'Set CRM_REHEARSAL_PGPASS to an operator-owned regular file with an absolute path.'
[[ $(stat -c '%a' -- "$passfile") == 600 ]] || die 'Password file must be mode 0600.'

# Do not inherit libpq service, routing, options, or password variables.
pg() {
  local client=$1 db=$2
  shift 2
  env -i PATH="$PATH" PGPASSFILE="$passfile" PGCONNECT_TIMEOUT=5 PGSSLMODE=prefer \
    PGAPPNAME=crm_restore_rehearsal LC_ALL=C "$client" \
    --host=127.0.0.1 --port="$port" --username="$db_user" --dbname="$db" --no-password "$@"
}
query() {
  local db=$1
  shift
  pg psql "$db" --no-psqlrc --quiet --no-align --tuples-only --set=ON_ERROR_STOP=1 "$@"
}

for db in "$source" "$target"; do
  [[ $(query "$db" -c "SELECT current_database() || '/' || host(inet_server_addr());") == "$db/127.0.0.1" ]] ||
    die 'Unexpected database identity or server address.'
done

check_empty() {
  [[ $(query "$target" -c "
    SELECT CASE WHEN
      NOT EXISTS (SELECT FROM pg_namespace WHERE nspname <> 'public' AND nspname <> 'information_schema'
                  AND left(nspname, 3) <> 'pg_')
      AND NOT EXISTS (SELECT FROM pg_depend WHERE refclassid = 'pg_namespace'::regclass
                       AND refobjid = 'public'::regnamespace)
      AND NOT EXISTS (SELECT FROM pg_extension WHERE extname <> 'plpgsql')
      AND NOT EXISTS (SELECT FROM pg_largeobject_metadata)
    THEN 'empty' ELSE 'nonempty' END;") == empty ]] ||
    die 'Refusing to restore to a target with existing objects.'
}

fingerprint() {
  query "$1" <<'SQL'
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;
SET LOCAL search_path = pg_catalog, public;
SELECT 'contacts', count(*), coalesce(max(id),0) FROM public.crm_contact;
SELECT 'products', count(*), coalesce(max(id),0) FROM public.crm_product;
SELECT 'invoices', count(*), coalesce(sum(total),0) FROM public.crm_invoice;
SELECT 'original sales', count(*), coalesce(sum(total),0), coalesce(sum(paid),0),
       coalesce(sum(credited),0), coalesce(sum(total - paid - credited),0) FROM public.crm_sale;
SELECT 'posted credits', count(*), coalesce(sum(total),0) FROM public.crm_sales_return;
SELECT 'recorded customer receipts', count(*), coalesce(sum(amount),0) FROM public.crm_sale_payment;
SELECT 'supplier returns', count(*), coalesce(sum(subtotal),0) FROM public.crm_purchase_return;
SELECT 'supplier cash records', count(*),
       coalesce(sum(amount) FILTER (WHERE type = 'PAYMENT'),0),
       coalesce(sum(amount) FILTER (WHERE type = 'REFUND'),0) FROM public.crm_supplier_settlement;
SELECT 'tracked purchase receipts', count(*), coalesce(sum(quantity),0) FROM public.crm_purchase_receipt_allocation;
SELECT 'quote approval policy', count(*), coalesce(sum(version),0) FROM public.crm_quote_approval_policy;
SELECT 'quote approval evidence', count(*), coalesce(sum(approved_total),0) FROM public.crm_quote_approval;
SELECT 'quote initial reviews', count(*), coalesce(sum(reviewed_total),0) FROM public.crm_quote_initial_approval;
SELECT 'consolidated invoice sale links', count(*), coalesce(sum(total),0) FROM public.crm_invoice_line;
SELECT 'customer refunds recorded', count(*), coalesce(sum(amount),0) FROM public.crm_customer_refund;
SELECT 'bank match changes', count(*), 0 FROM public.crm_bank_credit_event;
SELECT 'supplier invoice records', count(*), coalesce(sum(taxable_amount+tax_amount),0), coalesce(sum(withholding_amount),0) FROM public.crm_supplier_invoice;
SELECT 'supplier cash reference records', kind, count(*), coalesce(sum(amount),0) FROM public.crm_supplier_cash_event GROUP BY kind ORDER BY kind;
SELECT 'supplier linked bank debits', count(*), coalesce(sum(amount),0) FROM public.crm_supplier_debit_match;
SELECT 'return custody units', count(*), coalesce(sum(quantity),0) FROM public.crm_return_custody;
SELECT 'quarantine disposal records', count(*), 0 FROM public.crm_return_custody_disposal;
SELECT 'direct tracked sale units', count(*), coalesce(sum(quantity),0) FROM public.crm_direct_sale_allocation;
SELECT 'staff assignment releases', count(*), 0 FROM public.crm_staff_assignment_history;
SELECT 'staff outcome evidence', count(*), 0 FROM public.crm_staff_outcome;
SELECT 'manual operating cash evidence', count(*), coalesce(sum(amount),0) FROM public.crm_operating_disbursement;
SELECT 'inventory value observations', count(*), coalesce(sum(value_amount),0) FROM public.crm_inventory_valuation_observation;
SELECT 'authenticator enrollments', count(*), 0 FROM public.crm_account_protection WHERE authenticator_secret IS NOT NULL;
SELECT 'role action restrictions', count(*), 0 FROM public.crm_role_write_restriction WHERE restricted;
SELECT 'synthetic notification deliveries', status, count(*), sum(attempts)
FROM public.crm_notification_sandbox_delivery GROUP BY status ORDER BY status;
SELECT 'synthetic payment runs', count(*), coalesce(sum(matched_amount),0), coalesce(sum(events_seen),0)
FROM public.crm_payment_sandbox_run;
SELECT 'synthetic sign-in links', count(*), 0 FROM public.crm_sso_sandbox_identity;
SELECT 'customer shipments', count(*), 0 FROM public.crm_sales_shipment;
SELECT 'customer shipment units', count(*), coalesce(sum(quantity),0) FROM public.crm_sales_shipment_line;
SELECT 'customer shipment total', count(*), coalesce(sum(subtotal+tax),0) FROM public.crm_sales_shipment_line;
SELECT 'closed order remainders', count(*), 0 FROM public.crm_order_remainder_close;
SELECT 'closed remainder units', count(*), coalesce(sum(quantity),0) FROM public.crm_order_remainder_close_line;
SELECT 'unbilled remainder total', count(*), coalesce(sum(subtotal+tax),0) FROM public.crm_order_remainder_close_line;
SELECT 'tracked sales deliveries', count(*), coalesce(sum(quantity),0) FROM public.crm_order_stock_allocation;
SELECT 'tracked customer returns', count(*), coalesce(sum(quantity),0) FROM public.crm_sales_return_allocation;
SELECT 'tracked supplier returns', count(*), coalesce(sum(quantity),0) FROM public.crm_purchase_return_allocation;
SELECT 'booked expenses', count(*), coalesce(sum(amount),0) FROM public.crm_expense;
SELECT 'bank credits', count(*), coalesce(sum(amount),0) FROM public.crm_bank_credit;
SELECT 'stock ledger', count(*), coalesce(sum(quantity),0) FROM public.crm_stock_movement;
SELECT 'tracked stock ledger', count(*), coalesce(sum(quantity),0) FROM public.crm_stock_trace;
SELECT 'stock balance by product/warehouse',
       coalesce(md5(string_agg(jsonb_build_array(product_id, warehouse, qty)::text, E'\n'
                              ORDER BY product_id, warehouse COLLATE "C")), '')
FROM (SELECT product_id, warehouse, sum(quantity) AS qty
      FROM public.crm_stock_movement GROUP BY product_id, warehouse) AS balance;
SELECT 'tracked stock by identity/warehouse',
       coalesce(md5(string_agg(jsonb_build_array(identity_id, warehouse, qty)::text, E'\n'
                              ORDER BY identity_id, warehouse COLLATE "C")), '')
FROM (SELECT identity_id, warehouse, sum(quantity) AS qty
      FROM public.crm_stock_trace GROUP BY identity_id, warehouse) AS trace_balance;
SELECT 'Flyway history',
       coalesce(md5(string_agg(jsonb_build_array(installed_rank, version, checksum, success)::text, E'\n'
                              ORDER BY installed_rank)), '')
FROM public.flyway_schema_history;
COMMIT;
SQL
}

check_empty
work=$(mktemp -d "${TMPDIR:-/tmp}/crm-restore.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
start=$SECONDS
fingerprint "$source" > "$work/source-before"
pg pg_dump "$source" --format=custom --schema=public --no-owner --no-acl --file="$work/backup.dump"
fingerprint "$source" > "$work/source-after"
cmp -s "$work/source-before" "$work/source-after" ||
  die 'Source reconciliation changed during backup. Quiesce writers and rerun.'
# The independently pre-created target has its default public namespace. Some pg_dump
# versions include a CREATE SCHEMA public item even for an otherwise clean restore.
# Skip that item only; keep the target namespace and every archived object inside it.
env -i PATH="$PATH" LC_ALL=C pg_restore --list "$work/backup.dump" > "$work/full-toc"
awk '$0 !~ /^[0-9]+;[[:space:]]+[0-9]+[[:space:]]+[0-9]+[[:space:]]+SCHEMA[[:space:]]+-[[:space:]]+public([[:space:]]|$)/' \
  "$work/full-toc" > "$work/restore-toc"
[[ -s "$work/restore-toc" ]] || die 'Archive did not provide a usable restore table of contents.'
check_empty
pg pg_restore "$target" --single-transaction --exit-on-error --no-owner --no-acl \
  --use-list="$work/restore-toc" "$work/backup.dump"
fingerprint "$target" > "$work/target"
cmp -s "$work/source-after" "$work/target" ||
  die 'Restored reconciliation differs from source. Treat target as failed and investigate; it was not deleted.'
printf 'Restore rehearsal passed in %s seconds. Compared CRM financial totals, counts, per-location stock balances and Flyway history.\n' "$((SECONDS - start))"
