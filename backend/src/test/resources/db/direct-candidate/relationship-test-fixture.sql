-- Disposable integration fixture for pair grants and both block directions.
CREATE TABLE direct_test_relationship (
  account_low uuid NOT NULL REFERENCES users(id),
  account_high uuid NOT NULL REFERENCES users(id),
  binding uuid NOT NULL UNIQUE,
  block_low boolean NOT NULL DEFAULT false,
  block_high boolean NOT NULL DEFAULT false,
  PRIMARY KEY (account_low, account_high),
  CHECK (account_low < account_high)
);
