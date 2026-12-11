# Attachment fingerprint decision vectors

**WAITING FOR TV2 APPROVAL.** Each line inside a JSON block is the exact proposed UTF-8 byte sequence. Exclude the trailing newline. All bytes in these examples are ASCII.

## Vector 1

```json
["nexa-direct-media-r1","00000000-0000-4000-8000-000000000001","00000000-0000-4000-8000-000000000002","00000000-0000-4000-8000-000000000003","00000000-0000-4000-8000-000000000004","MEDIA","",[["00000000-0000-4000-8000-000000000005","aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"],["00000000-0000-4000-8000-000000000006","bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"]]]
```

SHA-256 `adfcdbbe10d1d322c7036c32d63fabe66517fd791fe5c8643bf56250a8d2eb83`. An exact admitted retry returns the same committed identity. Reordering either attachment or changing the body conflicts under the same admitted operation key.

## Vector 2

```json
["nexa-direct-media-r1","00000000-0000-4000-8000-000000000001","00000000-0000-4000-8000-000000000002","00000000-0000-4000-8000-000000000003","00000000-0000-4000-8000-000000000004","MEDIA","",[["00000000-0000-4000-8000-000000000006","bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"],["00000000-0000-4000-8000-000000000005","aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"]]]
```

SHA-256 `ed13a9c397df03545744bdd454d4d122c6068a7961714c46b67aff1ee423c8f0`. An exact admitted retry returns the same committed identity. Using these changed bytes against vector 1's already committed operation key conflicts after the existing requested and original disclosure checks.

## Vector 3

```json
["nexa-direct-media-r1","00000000-0000-4000-8000-000000000001","00000000-0000-4000-8000-000000000002","00000000-0000-4000-8000-000000000003","00000000-0000-4000-8000-000000000004","MEDIA","Hello",[["00000000-0000-4000-8000-000000000005","aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"],["00000000-0000-4000-8000-000000000006","bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"]]]
```

SHA-256 `efd160823709f806445e9f6581d4dab0ac9db4e323a7ba7035d03b02532613b1`. An exact admitted retry returns the same committed identity. Using these changed bytes against vector 1's already committed operation key conflicts after the existing requested and original disclosure checks.
