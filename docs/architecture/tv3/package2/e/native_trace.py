"""TV2 exact debug APK only, isolated proxy interruption and socket state samples. No packet payloads."""
import os,re,time,json,subprocess as sp,sys,threading,hashlib
from pathlib import Path
import yaml
from datetime import datetime, timezone
assert __debug__ and not any(os.getenv(k) for k in ['DOCKER_HOST','ADB_SERVER_SOCKET','ANDROID_ADB_SERVER_ADDRESS'])
root=Path(sys.argv[1])
mode=sys.argv[2]
assert mode in ('prepare','finalRemove','finalGroupLogout','finalRelay')
cfg=yaml.safe_load((root/'compose.yaml').read_text())
project=cfg['name']
assert re.fullmatch('nexa-day7-p0serv-[a-f0-9]{12}',project)
assert cfg['services']['app']['environment']['NEXA_PACKAGE2_ISOLATED']=='true'
assert not cfg['services']['db'].get('ports')
adb=['adb','-s','emulator-5582']
def run(cmd,**kw):
 return sp.check_output(cmd,stderr=sp.DEVNULL,timeout=15,**kw)
assert run(adb+['shell','getprop','ro.kernel.qemu']).strip()==b'1'
assert cfg['services']['sfu']['ports']==['127.0.0.1:37881:37881/tcp','127.0.0.1:37882:37882/udp']
assert cfg['services']['turn']['ports']==['127.0.0.1:3478:3478/udp','127.0.0.1:5349:5349/tcp']
assert all(cfg['services'][k]['environment']['NEXA_PACKAGE2_CALLS_FRESH']=='true' for k in ('app','replica'))
assert run(['docker','context','inspect','--format','{{.Endpoints.docker.Host}}']).startswith((b'npipe:',b'unix:'))
for name in ('app','replica','proxy'):
 container=project+'-'+name+'-1'
 label=run(['docker','inspect','-f','{{index .Config.Labels "com.docker.compose.project"}}',container]).decode().strip()
 assert label==project
 if name!='proxy':assert run(['docker','exec',container,'sha256sum','/run/stage/backend.jar']).decode().split()[0]=='95d9348a1d4be24c3f2833cdaa54205ec179b7c46d84a6e7abeb0ef650362fce'
if mode=='prepare':
 source=Path('docs/architecture/tv3/final-runtime/runtime/serving_probe.py').read_text()
 exec(source.split('def transmit():')[0],{'__name__':'__main__'})
 sys.exit(0)
users=json.loads((root/'accounts.json').read_text())
assert list(users)==['+12025550151','+12025550152','+12025550153']
jar='95d9348a1d4be24c3f2833cdaa54205ec179b7c46d84a6e7abeb0ef650362fce'
body=dict(ca=(root/'ca.pem').read_text(),release=jar)
for name,phone in zip('ab',users):body[name]=dict(phoneE164=phone,password=users[phone])
package='com.nexa.chat'
for suffix,path in [('',sys.argv[3]),('.test',sys.argv[4])]:
 apk=run(adb+['shell','pm','path',package+suffix]).decode().strip().removeprefix('package:')
 assert re.fullmatch('/data/app/[-A-Za-z0-9_/+=.~]+/base.apk',apk)
 assert run(adb+['shell','sha256sum',apk]).decode().split()[0]==hashlib.sha256(Path(path).read_bytes()).hexdigest()
assert run(adb+['shell','getprop','ro.boot.qemu.avd_name']).strip()==b'Medium_Phone_API_37.0'
private=adb+['shell','-T',"run-as com.nexa.chat sh -c "]
run(private[:-1]+[private[-1]+"'umask 077; cat > cache/group-input'"],input=json.dumps(body).encode())
service,port=('turn',5349) if mode=='finalRelay' else ('sfu',37881)
container=project+'-'+service+'-1'
stop=threading.Event()
def sample():
 last=None
 while not stop.is_set():
  try:
   data=run(['docker','exec',container,'cat','/proc/net/tcp','/proc/net/tcp6']).decode()
   count=sum(row.split()[3]=='01' for row in data.splitlines() if len(row.split())>4 and row.split()[1].endswith(':%04X'%port))
   host=sum(len(line.split())>=4 and line.split()[1]==b'127.0.0.1:'+str(port).encode() and b'ESTABLISHED' in line for line in run(['netstat','-an','-p','tcp']).splitlines())
   states=(count,host)
   if service=='turn':
    udp=run(['docker','exec',container,'cat','/proc/net/udp']).decode().splitlines()[1:]
    states+=(sum(49500<=int(row.split()[1].split(':')[1],16)<=49531 for row in udp),)
   if states!=last:print(time.time_ns()//1000000,service,port,'docker,host,allocations',states,flush=True)
   last=states
  except Exception:print('sample unavailable');return
  stop.wait(.25)
threading.Thread(target=sample,daemon=True).start()
def interrupt():
 while not stop.is_set():
  if b'CUT_PROXY_NOW' in run(adb+['logcat','-d','-T',str(start)+'.000','-s','P2LocalMedia:I']):
   print('cut',time.time(),flush=True)
   run(['docker','restart','-t','0',project+'-proxy-1'])
   return
  stop.wait(.35)
# Anchor the marker to device time; host time can differ after resume.
start=int(run(adb+['shell','date','+%s']).strip())
print('host UTC',datetime.now(timezone.utc).isoformat(),'device epoch',start,flush=True)
if mode=='finalRelay':threading.Thread(target=interrupt,daemon=True).start()
try:
 cmd=['shell','am','instrument','-w','-r','-e','class','com.nexa.chat.feature.messaging.realtime.GroupLifecycleExecutableTest#twoClientsAppAndReplica','-e','tv2GroupCandidate','true','-e','tv2Mode',mode,'com.nexa.chat.test/androidx.test.runner.AndroidJUnitRunner']
 result=sp.run(adb+cmd,capture_output=True,timeout=155).stdout.decode(errors='replace')
 print(mode,start,int(time.time()),'pass', 'OK (1 test)' in result)
 for item in re.findall(r'\((\w+\.(?:kt|java):\d+)\)',result)[:5]:print(item)
 log=run(adb+['logcat','-d','-v','epoch','-T',str(start)+'.000']).decode(errors='replace')
 for line in log.splitlines():
  if 'NativeGroup' in line or 'P2LocalMedia' in line:
   for m in re.findall(r'(?:remoteTone|remoteFrames|audio|video|generated|decoded|sent)=\d+',line):
    print(m)
  if 'New selected connection' in line:
   print('pair',re.findall(r'(?:host|relay|prflx|srflx):(?:tcp|udp)',line))
 for token in ('selected relay to relay','Both ended and released','Renewed lease','remote disconnected and sinks stopped','candidate error 701','received ICE rev=13','received ICE rev=14','New selected connection','DTLS handshake complete','CUT_PROXY_NOW','CA and IP SAN verified','checking issued certificate','37881','P2Relay','NativeGroup','TCP connect failed','Connection refused','SSL handshake failed'):
  print(token,log.count(token))
 if mode=='finalRelay':
  assert log.count('Renewed lease')>=2
  assert log.count('selected relay to relay')>=2
  assert 'CA and IP SAN verified' in log and 'CUT_PROXY_NOW' in log
 else:
  assert 'decoded ms=' in log and 'remote disconnected and sinks stopped' in log
 assert 'OK (1 test)' in result and 'INSTRUMENTATION_STATUS_CODE: -3' not in result
finally:
 stop.set()
 run(private[:-1]+[private[-1]+"'rm -f cache/group-input'"])
