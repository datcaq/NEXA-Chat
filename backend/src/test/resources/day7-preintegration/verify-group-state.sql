SELECT i.status AS invitation_status,
       i.responded_at IS NOT NULL AS invitation_answered,
       (SELECT count(*) FROM conversation_members m
        WHERE m.conversation_id = i.conversation_id AND m.status = 'ACTIVE') AS active_members
FROM group_invitations i
WHERE i.id = ? AND i.conversation_id = ?
