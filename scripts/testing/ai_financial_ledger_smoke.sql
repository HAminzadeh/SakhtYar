\set ON_ERROR_STOP on
BEGIN;
DO $$
DECLARE
    provider UUID := 'f7410000-0000-0000-0000-000000000001';
    model UUID := 'f7410000-0000-0000-0000-000000000002';
    price UUID := 'f7410000-0000-0000-0000-000000000003';
    policy UUID := 'f7410000-0000-0000-0000-000000000004';
    a UUID := 'f7410000-0000-0000-0000-000000000005';
    b UUID := 'f7410000-0000-0000-0000-000000000006';
    c UUID := 'f7410000-0000-0000-0000-000000000007';
    r ai_budget_reservation%ROWTYPE;
BEGIN
    INSERT INTO ai_provider(id,code,display_name,provider_type) VALUES(provider,'SYNTHETIC_LEDGER_CI','Synthetic','OLLAMA');
    INSERT INTO ai_model(id,provider_id,code,display_name,provider_model_id) VALUES(model,provider,'SYNTHETIC_LEDGER_CI','Synthetic','synthetic');
    INSERT INTO ai_price_revision(id,model_id,revision,currency,input_per_million,output_per_million,effective_from,source_ref,approved_by)
        VALUES(price,model,1,'USD',2,4,now()-interval '1 minute','synthetic','ci');
    INSERT INTO ai_budget_policy(id,scope_type,scope_code,monthly_budget,requests_per_minute,tokens_per_minute,budget_currency,ledger_start_month)
        VALUES(policy,'AGENT','SYNTHETIC_LEDGER_CI',0.006,2,3000,'USD',date_trunc('month',now() AT TIME ZONE 'UTC')::date);
    IF ai_quote_cost(1000,500,2,4) <> 0.004 OR ai_quote_cost(1,0,0.000001,0) <> 0.00000001 THEN RAISE EXCEPTION 'SMOKE_PRICE'; END IF;
    PERFORM ai_reserve_budget(policy,a,model,1000,500);
    BEGIN PERFORM ai_reserve_budget(policy,b,model,1000,500); RAISE EXCEPTION 'SMOKE_EXPECTED_DENIAL';
    EXCEPTION WHEN raise_exception THEN IF SQLERRM <> 'AI_BUDGET_MONTHLY_LIMIT' THEN RAISE; END IF; END;
    PERFORM ai_reconcile_budget(policy,a,NULL,NULL);
    SELECT * INTO r FROM ai_budget_reservation WHERE policy_id=policy AND attempt_id=a;
    IF r.state IS DISTINCT FROM 'UNKNOWN' OR r.actual_cost IS NOT NULL OR r.reserved_cost IS DISTINCT FROM 0.004 THEN RAISE EXCEPTION 'SMOKE_UNKNOWN'; END IF;
    PERFORM ai_reconcile_budget(policy,a,500,0);
    PERFORM ai_reconcile_budget(policy,a,500,0);
    BEGIN PERFORM ai_reconcile_budget(policy,a,501,0); RAISE EXCEPTION 'SMOKE_EXPECTED_DENIAL';
    EXCEPTION WHEN raise_exception THEN IF SQLERRM <> 'AI_RECONCILIATION_CONFLICT' THEN RAISE; END IF; END;
    PERFORM ai_reserve_budget(policy,b,model,1000,500);
    BEGIN PERFORM ai_reserve_budget(policy,b,model,1,1); RAISE EXCEPTION 'SMOKE_EXPECTED_DENIAL';
    EXCEPTION WHEN raise_exception THEN IF SQLERRM <> 'AI_RESERVATION_DUPLICATE' THEN RAISE; END IF; END;
    BEGIN PERFORM ai_reserve_budget(policy,c,model,1,1); RAISE EXCEPTION 'SMOKE_EXPECTED_DENIAL';
    EXCEPTION WHEN raise_exception THEN IF SQLERRM <> 'AI_BUDGET_REQUEST_RATE' THEN RAISE; END IF; END;
    PERFORM ai_reconcile_budget(policy,b,1001,500);
    SELECT * INTO r FROM ai_budget_reservation WHERE policy_id=policy AND attempt_id=b;
    IF r.state IS DISTINCT FROM 'OVERRUN' OR r.actual_cost IS DISTINCT FROM 0.004002 THEN RAISE EXCEPTION 'SMOKE_OVERRUN'; END IF;
    BEGIN UPDATE ai_price_revision SET input_per_million=0 WHERE id=price; RAISE EXCEPTION 'SMOKE_EXPECTED_DENIAL';
    EXCEPTION WHEN raise_exception THEN IF SQLERRM <> 'AI_PRICE_REVISION_IMMUTABLE' THEN RAISE; END IF; END;
    UPDATE ai_budget_policy SET requests_per_minute=NULL,tokens_per_minute=NULL,budget_currency='EUR' WHERE id=policy;
    BEGIN PERFORM ai_reserve_budget(policy,c,model,1,1); RAISE EXCEPTION 'SMOKE_EXPECTED_DENIAL';
    EXCEPTION WHEN raise_exception THEN IF SQLERRM <> 'AI_BUDGET_PRICE_OR_CUTOVER_UNKNOWN' THEN RAISE; END IF; END;
    RAISE NOTICE 'PASS: synthetic price, atomic reservation, settlement, unknown hold, duplicate, rate, overrun and currency';
END;
$$;
ROLLBACK;
