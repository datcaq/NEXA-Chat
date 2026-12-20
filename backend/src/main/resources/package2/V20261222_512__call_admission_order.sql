-- Existing rows keep their unknown ordinal. Never infer historical order.
CREATE SEQUENCE p2_direct_invite_order;
ALTER TABLE p2_call_route ADD COLUMN invite_order bigint;
ALTER TABLE p2_call_route ALTER COLUMN invite_order SET DEFAULT nextval('p2_direct_invite_order');
ALTER SEQUENCE p2_direct_invite_order OWNED BY p2_call_route.invite_order;
