-- Additive, inactive foundation. Gateway's existing fail-closed budget guard remains active.
-- No live prices, limits or reservations are seeded. Functions are SECURITY INVOKER.
CREATE TABLE ai_price_revision (
    id UUID PRIMARY KEY,
    model_id UUID NOT NULL REFERENCES ai_model(id) ON DELETE RESTRICT,
    revision BIGINT NOT NULL CHECK (revision > 0),
    currency VARCHAR(3) NOT NULL CHECK (currency IN ('USD','EUR','IRR')),
    input_per_million NUMERIC(18,6) NOT NULL CHECK (input_per_million BETWEEN 0 AND 999999999999.999999),
    output_per_million NUMERIC(18,6) NOT NULL CHECK (output_per_million BETWEEN 0 AND 999999999999.999999),
    effective_from TIMESTAMPTZ NOT NULL,
    source_ref VARCHAR(500) NOT NULL CHECK (length(btrim(source_ref)) > 0),
    approved_by VARCHAR(200) NOT NULL CHECK (length(btrim(approved_by)) > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (model_id, revision)
);
CREATE INDEX idx_ai_price_revision_effective ON ai_price_revision(model_id,effective_from DESC,revision DESC);
CREATE FUNCTION ai_price_revision_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'AI_PRICE_REVISION_IMMUTABLE';
END;
$$;
CREATE TRIGGER trg_ai_price_revision_immutable BEFORE UPDATE OR DELETE ON ai_price_revision
FOR EACH ROW EXECUTE FUNCTION ai_price_revision_immutable();

-- Legacy policies intentionally remain currency/cutover NULL (blocked by gateway).
ALTER TABLE ai_budget_policy ADD COLUMN budget_currency VARCHAR(3)
    CHECK (budget_currency IN ('USD','EUR','IRR'));
ALTER TABLE ai_budget_policy ADD COLUMN ledger_start_month DATE
    CHECK (extract(day FROM ledger_start_month) = 1);
CREATE TABLE ai_budget_reservation (
    policy_id UUID NOT NULL REFERENCES ai_budget_policy(id) ON DELETE RESTRICT,
    attempt_id UUID NOT NULL,
    model_id UUID NOT NULL REFERENCES ai_model(id) ON DELETE RESTRICT,
    price_revision_id UUID REFERENCES ai_price_revision(id) ON DELETE RESTRICT,
    currency VARCHAR(3) CHECK (currency IN ('USD','EUR','IRR')),
    input_rate NUMERIC(18,6), output_rate NUMERIC(18,6),
    reserved_input BIGINT NOT NULL CHECK (reserved_input BETWEEN 0 AND 2097152),
    reserved_output BIGINT NOT NULL CHECK (reserved_output BETWEEN 0 AND 2097152),
    reserved_cost NUMERIC(24,8) CHECK (reserved_cost >= 0),
    actual_input BIGINT CHECK (actual_input BETWEEN 0 AND 2097152),
    actual_output BIGINT CHECK (actual_output BETWEEN 0 AND 2097152),
    actual_cost NUMERIC(24,8) CHECK (actual_cost >= 0),
    state VARCHAR(12) NOT NULL CHECK (state IN ('RESERVED','SETTLED','UNKNOWN','OVERRUN')),
    reserved_at TIMESTAMPTZ NOT NULL,
    settled_at TIMESTAMPTZ,
    PRIMARY KEY (policy_id, attempt_id),
    CHECK ((price_revision_id IS NULL AND currency IS NULL AND input_rate IS NULL AND output_rate IS NULL AND reserved_cost IS NULL)
        OR (price_revision_id IS NOT NULL AND currency IS NOT NULL AND input_rate IS NOT NULL AND output_rate IS NOT NULL AND reserved_cost IS NOT NULL)),
    CHECK ((actual_input IS NULL) = (actual_output IS NULL)),
    CHECK ((state IN ('RESERVED','UNKNOWN') AND actual_input IS NULL AND actual_cost IS NULL)
        OR (state IN ('SETTLED','OVERRUN') AND actual_input IS NOT NULL)),
    CHECK ((state = 'RESERVED') = (settled_at IS NULL))
);
CREATE INDEX idx_ai_budget_reservation_window ON ai_budget_reservation(policy_id,reserved_at);

CREATE FUNCTION ai_quote_cost(i BIGINT, o BIGINT, ir NUMERIC, outr NUMERIC) RETURNS NUMERIC
LANGUAGE plpgsql IMMUTABLE STRICT AS $$
BEGIN
    IF i < 0 OR o < 0 OR i > 2097152 OR o > 2097152 OR ir NOT BETWEEN 0 AND 999999999999.999999 OR outr NOT BETWEEN 0 AND 999999999999.999999 THEN
        RAISE EXCEPTION 'AI_PRICE_INVALID';
    END IF;
    RETURN ceil((i * ir + o * outr) * 100) / 100000000;
END;
$$;

-- Single-policy atomic primitive. A future trusted gateway must resolve ALL scopes,
-- acquire policy locks in stable ID order, reserve in one independent transaction,
-- commit before provider execution, and reconcile in a separate transaction.
CREATE FUNCTION ai_reserve_budget(p_policy UUID,p_attempt UUID,p_model UUID,p_input BIGINT,p_output BIGINT)
RETURNS void LANGUAGE plpgsql VOLATILE SECURITY INVOKER SET search_path = pg_catalog, public AS $$
DECLARE
    b public.ai_budget_policy%ROWTYPE;
    price public.ai_price_revision%ROWTYPE;
    moment TIMESTAMPTZ;
    month_start TIMESTAMPTZ;
    month_date DATE;
    recent_count BIGINT;
    recent_tokens NUMERIC;
    month_cost NUMERIC;
    cost NUMERIC;
BEGIN
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION 'AI_BUDGET_READ_COMMITTED_REQUIRED';
    END IF;
    IF p_attempt IS NULL OR p_model IS NULL OR p_input IS NULL OR p_output IS NULL
        OR p_input < 0 OR p_output < 0 OR p_input > 2097152 OR p_output > 2097152 THEN
        RAISE EXCEPTION 'AI_RESERVATION_INVALID';
    END IF;
    SELECT * INTO b FROM public.ai_budget_policy WHERE id=p_policy FOR UPDATE;
    IF NOT FOUND OR NOT b.enabled OR (b.monthly_budget IS NULL AND b.requests_per_minute IS NULL AND b.tokens_per_minute IS NULL)
        OR b.monthly_budget NOT BETWEEN 0 AND 999999999999.999999 OR b.requests_per_minute < 0 OR b.tokens_per_minute < 0 THEN
        RAISE EXCEPTION 'AI_BUDGET_POLICY_INVALID';
    END IF;
    IF EXISTS (SELECT 1 FROM public.ai_budget_reservation WHERE policy_id=p_policy AND attempt_id=p_attempt) THEN
        RAISE EXCEPTION 'AI_RESERVATION_DUPLICATE';
    END IF;
    moment := clock_timestamp();
    month_date := date_trunc('month',moment AT TIME ZONE 'UTC')::date;
    month_start := month_date::timestamp AT TIME ZONE 'UTC';
    SELECT * INTO price FROM public.ai_price_revision WHERE model_id=p_model AND effective_from <= moment
        ORDER BY effective_from DESC,revision DESC LIMIT 1;
    IF FOUND THEN cost := public.ai_quote_cost(p_input,p_output,price.input_per_million,price.output_per_million); END IF;
    SELECT count(*),coalesce(sum(greatest(reserved_input,coalesce(actual_input,0)) + greatest(reserved_output,coalesce(actual_output,0))),0)
        INTO recent_count,recent_tokens FROM public.ai_budget_reservation
        WHERE policy_id=p_policy AND reserved_at > moment - interval '60 seconds';
    IF b.requests_per_minute IS NOT NULL AND recent_count >= b.requests_per_minute THEN RAISE EXCEPTION 'AI_BUDGET_REQUEST_RATE'; END IF;
    IF b.tokens_per_minute IS NOT NULL AND recent_tokens+p_input+p_output > b.tokens_per_minute THEN RAISE EXCEPTION 'AI_BUDGET_TOKEN_RATE'; END IF;
    IF b.monthly_budget IS NOT NULL THEN
        IF cost IS NULL OR b.budget_currency IS NULL OR price.currency IS DISTINCT FROM b.budget_currency
            OR b.ledger_start_month IS NULL OR b.ledger_start_month > month_date THEN
            RAISE EXCEPTION 'AI_BUDGET_PRICE_OR_CUTOVER_UNKNOWN';
        END IF;
        IF EXISTS (SELECT 1 FROM public.ai_budget_reservation WHERE policy_id=p_policy AND reserved_at >= month_start
            AND (reserved_cost IS NULL OR currency IS DISTINCT FROM b.budget_currency)) THEN
            RAISE EXCEPTION 'AI_BUDGET_HISTORICAL_COST_UNKNOWN';
        END IF;
        SELECT coalesce(sum(coalesce(actual_cost,reserved_cost)),0) INTO month_cost
            FROM public.ai_budget_reservation WHERE policy_id=p_policy AND reserved_at >= month_start;
        IF month_cost + cost > b.monthly_budget THEN RAISE EXCEPTION 'AI_BUDGET_MONTHLY_LIMIT'; END IF;
    END IF;
    INSERT INTO public.ai_budget_reservation(policy_id,attempt_id,model_id,price_revision_id,currency,input_rate,output_rate,
        reserved_input,reserved_output,reserved_cost,state,reserved_at)
    VALUES(p_policy,p_attempt,p_model,price.id,price.currency,price.input_per_million,price.output_per_million,
        p_input,p_output,cost,'RESERVED',moment);
END;
$$;

-- Null usage is unknown, never zero. UNKNOWN holds the complete reservation until verified usage arrives.
-- Actual overrun is recorded rather than silently clamped to the reservation.
CREATE FUNCTION ai_reconcile_budget(p_policy UUID,p_attempt UUID,p_input BIGINT,p_output BIGINT)
RETURNS void LANGUAGE plpgsql VOLATILE SECURITY INVOKER SET search_path = pg_catalog, public AS $$
DECLARE r public.ai_budget_reservation%ROWTYPE;
BEGIN
    IF (p_input IS NULL) <> (p_output IS NULL) OR p_input < 0 OR p_output < 0 OR p_input > 2097152 OR p_output > 2097152 THEN
        RAISE EXCEPTION 'AI_RECONCILIATION_INVALID';
    END IF;
    -- Same lock order as reserve; serializes month/rate calculation with reconciliation.
    PERFORM 1 FROM public.ai_budget_policy WHERE id=p_policy FOR UPDATE;
    SELECT * INTO r FROM public.ai_budget_reservation WHERE policy_id=p_policy AND attempt_id=p_attempt FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'AI_RESERVATION_NOT_FOUND'; END IF;
    IF r.state IN ('SETTLED','OVERRUN') THEN
        IF r.actual_input IS NOT DISTINCT FROM p_input AND r.actual_output IS NOT DISTINCT FROM p_output THEN RETURN; END IF;
        RAISE EXCEPTION 'AI_RECONCILIATION_CONFLICT';
    END IF;
    IF p_input IS NULL THEN
        IF r.state='UNKNOWN' THEN RETURN; END IF;
        UPDATE public.ai_budget_reservation SET state='UNKNOWN',settled_at=clock_timestamp()
            WHERE policy_id=p_policy AND attempt_id=p_attempt;
        RETURN;
    END IF;
    UPDATE public.ai_budget_reservation SET actual_input=p_input,actual_output=p_output,
        actual_cost=public.ai_quote_cost(p_input,p_output,r.input_rate,r.output_rate),
        state=CASE WHEN p_input>r.reserved_input OR p_output>r.reserved_output THEN 'OVERRUN' ELSE 'SETTLED' END,
        settled_at=clock_timestamp() WHERE policy_id=p_policy AND attempt_id=p_attempt;
END;
$$;
-- No public execution grants. Explicit application role/privilege design and multi-scope
-- trusted admission are prerequisites before enabling these functions in the Gateway.
REVOKE ALL ON FUNCTION ai_reserve_budget(UUID,UUID,UUID,BIGINT,BIGINT) FROM PUBLIC;
REVOKE ALL ON FUNCTION ai_reconcile_budget(UUID,UUID,BIGINT,BIGINT) FROM PUBLIC;
REVOKE ALL ON FUNCTION ai_price_revision_immutable() FROM PUBLIC;
REVOKE ALL ON FUNCTION ai_quote_cost(BIGINT,BIGINT,NUMERIC,NUMERIC) FROM PUBLIC;
REVOKE ALL ON TABLE ai_price_revision,ai_budget_reservation FROM PUBLIC;
