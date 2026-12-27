# TV2 Android integration for TV3 2585baa9

Base the integration on TV1 11d59403592cf2afec51cd4b807e4a9844aa4bd5. Keep its ForegroundSocket, IncomingNotice, call history reconciliation and GROUP binding. Do not layer the experimental SessionCalls host over it.

Use the private Package 2 launcher with NEXA_LOCAL_PEER_PROBE and NEXA_LOCAL_GROUP_QR_PROBE set to 1 only in its process. Use the matching disposable CA and normal hostname verification. On debug builds pass -PnexaStagePeerAvatar=true and -PnexaStageGroupQr=true independently as needed. Both default off and release forces both off. These flags are local opt-ins, never public discovery aliases.

## TV1 binding

Use PrivateProjection.attach with the existing ForegroundAuthSession, verified Inbox Scope, OkHttp template, HTTPS root, currentLineage predicate, main executor, clear callback and error consumer. Create one instance per image slot or QR flow on the main thread. The predicate must recheck the currently displayed peer, DIRECT authority, visibility and exact reference or owner membership period and invitation. The adapter checks account, epoch and server session. The clear callback should remove the displayed data, including decoded images and queued image-loader results. Never persist these values.

* Call avatar(ref, receive) with Summary.avatarRef(), Conversation.getAvatarRef() or friends Person.avatarRef. Use only a current projection. The authenticated read returns encoded PNG/JPEG bytes. Decode off the UI thread and fence the completion against the same slot generation. Clear on missing metadata. Invalidate before refreshing on SUMMARY_CHANGED, reconnect, resume, role, relationship or privacy changes. Close on logout, replacement, retirement or view disposal.
* Create an ordinary invitation for one eligible recipient first. Call issueOrRefresh with group, invitation, owner period, a new operation UUID and null for issue or the previous opaque for refresh. Retain the exact operation and input in memory only for ambiguous retries. Display only the returned opaque UUID in the QR. Discard at server expiresAt. Revoke affects just the QR.
* Scan with preview. Never join on scan. Only a separate user action may call confirm with the current Preview. Confirm consumes that preview. Refresh membership and Inbox before entry. A server receipt is not authority. Repeat preview if a response was lost. Keep cancellation of the underlying invitation separate.
* Status 0 indicates a local transport or decoding failure. Retire on 401, discard on concealed 404, refetch on 409. Respect validation, rate limiting and service errors. Never log raw QR values, authorization, private images or request URLs.
