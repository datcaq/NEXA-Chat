# TV3 FLYWAY MIGRATION REPORT

D02 FAIL for migration lineage. SPRING_FLYWAY_ENABLED=false, zero flyway_schema_history tables. Disposable bootstrap uses mounted SQL scripts. V1 file and /bootstrap/01-v1.sql SHA-256 2cfebe067434c21a5b2ac7f1150ad9c5c34e9bdf21a4439fa2bab71e227e32b3. See runtime.txt for all mounts. File equality cannot establish Flyway applied checksum, baseline, success, pending versions or order. Do not repair or baseline this database. Validate the approved chain separately on a fresh disposable instance before relying on migrations.
