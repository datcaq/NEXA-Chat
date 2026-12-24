-- Isolated, addressed transport only. No membership grant is stored here.
CREATE TABLE p2_group_qr (
 invitation_id uuid NOT NULL REFERENCES group_invitations(id),
 operation_id uuid NOT NULL,
 issuer_period uuid NOT NULL REFERENCES group_candidate_membership_periods(id),
 opaque uuid NOT NULL UNIQUE,
 previous uuid,
 issued_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 retired boolean NOT NULL DEFAULT false,
 accepted_period uuid REFERENCES group_candidate_membership_periods(id),
 PRIMARY KEY(invitation_id,operation_id)
);
CREATE UNIQUE INDEX p2_group_qr_current ON p2_group_qr(invitation_id) WHERE NOT retired;
