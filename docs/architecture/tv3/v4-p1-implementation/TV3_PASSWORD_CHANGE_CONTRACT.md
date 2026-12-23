# Password rotation · internal only

No HTTP registration or discovery. Proposed POST /api/v1/auth/reauth with password and purpose PASSWORD_CHANGE returns a short-lived proof and expiresAt. POST /api/v1/users/me/password with proof and newPassword returns 204. TV1 must approve reauthentication strength, proof lifetime and password policy before implementing the single-use session-bound proof. No OTP.

PasswordRotation.change accepts a trusted user and session, current password and replacement. It locks the enabled account and validates the session twice. Five attempts per account per five-minute database window, including successful operations. Wrong proof of the current password, blank, unchanged or over 72 UTF-8 bytes are denied. The upper bound follows the bcrypt encoder limit. No additional complexity policy was found in login. A change atomically retires every session including the caller. PostgreSQL login verifies again under the account lock to reject an old verification racing rotation. This adds a second password verification on successful login.

No password fields in response or generated DTO logs. Runtime log pattern scan found zero bearer, bcrypt or JSON credential markers. Do not use request logging. See the regression matrix for the distinction between internal and HTTP tests.
