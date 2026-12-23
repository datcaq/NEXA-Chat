# WSS membership period

Backend source `8c17f2eec987232074d50b47177c6c6c7dfec9ef` adds SEND v2. The rejoin regression attempts an old subscription and an old period on the fresh socket before attempting valid SEND and an exact replay. Rejected operations leave the sequence unchanged. The fresh operation advances sequence once. The Android rollout remains outstanding. [Wire details](TV3_FINAL_P0_API_CONTRACT.md) · [Test execution](TV3_FINAL_TEST_EXECUTION_REPORT.md)
