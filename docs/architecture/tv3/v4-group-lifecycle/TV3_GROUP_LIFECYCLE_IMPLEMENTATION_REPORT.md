# Change summary

Both GroupLifecycleController and GroupLifecycleService now accept serving-candidate as well as direct-disposable-test with the original dependencies. ServingGuard checks transfer storage when enabled. The launcher enables lifecycle only on the two progress-aware serving nodes, with a 2 second poll. Production defaults, R08, R05, Android and V1 are unchanged.

The original conversation lock, account/session fence, trigger-written durable period retirement and after-commit visibility through PostgreSQL are reused. No second event system. Failed attempts and runtime summaries appear in results.json. A negative test initially supplied only the last of two visible IDs. The 400 was correct and is now asserted before the successful ordered-prefix test. No assertion was removed. The extra race driver initially split a source prefix at the wrong marker. It was corrected before running the race cases.
