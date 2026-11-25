-- Undo 0016: drop the added indexes and restore the default EXECUTE grant. Table comments are left (harmless).
drop index if exists public.event_chat_messages_sender_id_idx, public.partner_messages_sender_id_idx,
  public.partner_reports_reporter_id_idx, public.partner_swipes_target_id_idx,
  wallet.ledger_txns_eid_idx, wallet.payments_vendor_id_idx, wallet.payments_organizer_id_idx,
  wallet.staff_vendor_id_idx, wallet.staff_organizer_id_idx, wallet.ticket_refunds_lot_id_idx,
  wallet.tills_registered_by_idx, wallet.tills_vendor_id_idx, wallet.topups_eid_idx;
grant execute on function public.rls_auto_enable() to public;
