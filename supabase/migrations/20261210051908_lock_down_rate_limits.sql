-- The rate-limit table is only an implementation detail of the
-- SECURITY DEFINER RPC public.wesal_turn_allow(). Direct anon/authenticated
-- access lets clients inspect or tamper with rate-limit counters.
ALTER TABLE public.wesal_rate_limits ENABLE ROW LEVEL SECURITY;
REVOKE ALL PRIVILEGES ON TABLE public.wesal_rate_limits FROM PUBLIC;
REVOKE ALL PRIVILEGES ON TABLE public.wesal_rate_limits FROM anon, authenticated;
