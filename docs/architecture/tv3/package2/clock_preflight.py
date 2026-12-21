"""Disposable host/Docker/PostgreSQL clock preflight. No clock writes or network listeners."""
import json, os, secrets, subprocess as sp, sys, time
from pathlib import Path

def require(ok, why):
    if not ok:
        raise RuntimeError(why)

def command(*args, **kwargs):
    return sp.check_output(args, timeout=60, stderr=sp.PIPE, **kwargs).decode().strip()

def measure():
    require(not os.getenv("DOCKER_HOST") and
            command("docker","context","inspect","--format","{{.Endpoints.docker.Host}}").startswith(("npipe:", "unix:")),
            "local Docker only")
    label="nexa-clock-"+secrets.token_hex(10)
    # No port or network. tmpfs is unsuitable for restart so use a private anonymous volume.
    cid=command("docker","run","-d","--network","none","--name",label,
                "-e","POSTGRES_PASSWORD","postgres:16.16-alpine",
                env=dict(os.environ,POSTGRES_PASSWORD=secrets.token_urlsafe(32)))
    require(len(cid)==64 and all(c in "0123456789abcdef" for c in cid),"unexpected container ID")
    try:
        for epoch in range(2):
            if epoch:
                command("docker","restart",cid)
            for _ in range(50):
                try:
                    command("docker","exec",cid,"pg_isready","-h","127.0.0.1","-U","postgres")
                    break
                except sp.CalledProcessError:
                    time.sleep(.4)
            else:
                raise RuntimeError("clock database unavailable")
            sql="""select (extract(epoch from transaction_timestamp())*1000000)::bigint,
              (extract(epoch from statement_timestamp())*1000000)::bigint,
              (extract(epoch from clock_timestamp())*1000000)::bigint,
              (extract(epoch from pg_postmaster_start_time())*1000000)::bigint,
              current_setting('server_version_num');"""
            # Each iteration is an independent transaction. No artificial database times.
            for _ in range(24):
                h=time.time_ns()//1000
                m=time.monotonic_ns()//1000
                row=command("docker","exec",cid,"psql","-XAtq","-U","postgres","-c",sql)
                tx,stmt,wall,started,version=map(int,row.split("|"))
                require(version==160016,"PostgreSQL version")
                yield dict(epoch=epoch,host=h,end=time.time_ns()//1000,mono=m,
                           tx=tx,statement=stmt,wall=wall,started=started)
    finally:
        command("docker","rm","-f","-v",cid)

def faults(rows):
    for i,r in enumerate(rows):
        if r["wall"]<max(r["tx"],r["statement"]):
            yield i,"backward within transaction"
        if r["end"]<r["host"]:
            yield i,"host reversal"
        if i:
            prev=rows[i-1]
            if r["wall"]<prev["wall"]:
                yield i,"database reversal"
            if r["host"]<prev["end"] or r["mono"]<prev["mono"]:
                yield i,"host discontinuity"
            # Host request bounds give an interval for the DB-to-host offset.
            # Non-overlap reports a clock inconsistency; never adjust a security deadline.
            if r["wall"]-r["end"]>prev["wall"]-prev["host"] or r["wall"]-r["host"]<prev["wall"]-prev["end"]:
                yield i,"offset discontinuity"

if __name__=="__main__":
    rows=list(measure())
    issues=list(faults(rows))
    with Path(sys.argv[1]).open("x") as out:
        json.dump(dict(units="microseconds",samples=rows,issues=issues),out,indent=2)
    print("Independent PostgreSQL 16.16 clock samples",len(rows),"issues",len(issues))
    require(not issues,"clock uncertain: withhold stable certification")
