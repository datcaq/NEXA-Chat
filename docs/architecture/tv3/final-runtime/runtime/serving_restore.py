"""Private PostgreSQL clone only. Run after serving_premium.py."""
from pathlib import Path
src=Path(__file__).with_name("serving_probe.py").read_text()
exec(src.split("fixture=Path(")[0])
require(sql("select to_regclass('premium_serving_opt_in') is not null")=="t","premium serving only")
clone="rehearsal_"+secrets.token_hex(6)
backup=docker("exec","-T","db","pg_dump","-U","nexa_staging","-Fc",DB)
docker("exec","-T","db","createdb","-U","nexa_staging",clone)
docker("exec","-T","db","pg_restore","-U","nexa_staging","-e","-d",clone,data=backup)
for table in ("premium_canonical","direct_text_messages","group_candidate_text_messages","candidate_typed_operation","lab_typed","lab_audience","candidate_group_upload","candidate_direct_reply","candidate_group_reply",
              "premium_recipient_receipt","candidate_delivery","candidate_reaction","premium_lab_history"):
    check="select md5(string_agg(md5(row_to_json(x)::text),'' order by md5(row_to_json(x)::text))) from "+table+" x"
    require(sql(check) and sql(check)==sql(check,clone),"restore "+table)
print("PASS restored 13 table digests including Flyway lineage on isolated clone")

# Reread stored bytes in the clone, not just a catalog entry.
for check in (
    "select count(*) from candidate_group_upload u join group_candidate_text_messages m on m.id=u.message_id and m.conversation_id=u.conversation_id where u.checksum=encode(sha256(u.content),'hex')",
    "select count(*) from lab_typed x join candidate_typed_operation o using(actor,operation) where kind='VOICE' and o.fingerprint=encode(sha256(o.content),'hex')"):
    require(sql(check)==sql(check,clone) and int(sql(check))>0,"restored attachment graph")
require(sql("select count(*) from candidate_group_upload where encode(sha256(content),'hex')<>checksum",clone)=="0","group file integrity")
print("PASS clone GROUP and VOICE byte checksums with linkage")


# Re-execute only the actual migration admission check on the populated clone.
migration=Path("backend/src/main/resources/premium-unified/V20261219_2__canonical.sql").read_bytes()
guard=migration.split(b"CREATE TABLE premium_canonical",1)[0]
require(b"RAISE EXCEPTION" in guard and int(sql("select count(*) from lab_typed",clone))>0,"guard fixture")
blocked=subprocess.run(cmd+["exec","-T","db","psql","-XAtq","-v","ON_ERROR_STOP=1","-U","nexa_staging","-d",clone],
                       input=guard,capture_output=True,timeout=30)
require(blocked.returncode!=0 and b"Legacy typed lane requires independent reconciliation" in blocked.stderr,"legacy conversion must fail closed")
print("PASS populated typed data rejected by migration precondition on restored clone")
