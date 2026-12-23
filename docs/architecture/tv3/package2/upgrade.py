"""Disposable copy only. Run before and after the isolated Package 2 upgrade."""
from pathlib import Path
src=Path("docs/architecture/tv3/final-runtime/runtime/serving_probe.py").read_text()
exec(src.split("fixture=Path(")[0])
tables=["users","nexa_auth_candidate.accounts","nexa_relationship_candidate.direct_authority_grants",
        "group_candidate_membership_periods","direct_text_messages","group_candidate_text_messages",
        "premium_canonical","candidate_group_upload","candidate_typed_operation","premium_lab_history"]
def snapshot(db):
    return {t:sql("select count(*)||':'||coalesce(md5(string_agg(md5(row_to_json(x)::text),'' order by md5(row_to_json(x)::text))),'') from "+t+" x",db) for t in tables}
state=root/"baseline-digests.json"
if sys.argv[2]=="before":
    require(sql("select to_regclass('package2_history') is null")=="t","expected Pre-V4")
    before=snapshot(DB)
    require(all(not value.startswith("0:") for value in before.values()),"populated baseline required")
    state.write_text(json.dumps(before))
    print("PASS populated Pre-V4",len(before),"digests")
elif sys.argv[2]=="after":
    require(snapshot(DB)==json.loads(state.read_text()),"data changed")
    require(sql("select count(*) from package2_history where type='SQL' and success")=="17","migration count")
    print("PASS seventeen migrations, ten populated table digests unchanged")
elif sys.argv[2]=="restore":
    clone="p2clone_"+secrets.token_hex(6)
    backup=docker("exec","-T","db","pg_dump","-U","nexa_staging","-Fc",DB)
    docker("exec","-T","db","createdb","-U","nexa_staging",clone)
    docker("exec","-T","db","pg_restore","-U","nexa_staging","-e","-d",clone,data=backup)
    tables.extend(sql("select tablename from pg_tables where schemaname='public' and (tablename like 'p2_%' or tablename='package2_history')").splitlines())
    require(snapshot(DB)==snapshot(clone),"clone drift")
    print("PASS pg_dump and pg_restore",len(tables),"tables")
    # Abort a DDL transaction on a private clone; the owner guard must still reject live groups with zero owners.
    require(sql("select count(*) from p2_group_closures",clone)!="0","missing tombstone")
    check=sql("""do $$ begin
      begin
        create table p2_failure_probe(id integer);
        insert into p2_group_closures(conversation_id) values(null);
      exception when not_null_violation then null; end;
    end $$;select to_regclass('p2_failure_probe') is null""",clone)
    require(check=="t","DDL rollback")
    print("PASS clone DDL rollback")
else: raise ValueError("before, after or restore")
