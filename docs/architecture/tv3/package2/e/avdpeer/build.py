from pathlib import Path
import hashlib,shutil,subprocess as sp,tempfile,sys
cwd=Path(__file__).resolve().parent
def go(*args):return sp.check_output(['go',*args],cwd=cwd,text=True).strip()
go('mod','download','github.com/livekit/server-sdk-go/v2')
src=Path(go('env','GOMODCACHE'))/'github.com/livekit/server-sdk-go/v2@v2.6.0/transport.go'
assert hashlib.sha256(src.read_bytes()).hexdigest()=='39d665b02c86d85fa0850edd8dc920f35a282a64241251cfcc7d9eda5268847e'
with tempfile.TemporaryDirectory() as tmp:
    sdk=Path(tmp)/'sdk'
    shutil.copytree(src.parent,sdk,copy_function=shutil.copyfile)
    file=sdk/'transport.go'
    file.write_text(src.read_text().replace('se := webrtc.SettingEngine{}','se := webrtc.SettingEngine{}\n se.SetNetworkTypes([]webrtc.NetworkType{webrtc.NetworkTypeTCP4, webrtc.NetworkTypeUDP4})'))
    mod=Path(tmp)/'test.mod'
    mod.write_text((cwd/'go.mod').read_text()+'\nreplace github.com/livekit/server-sdk-go/v2 => ./sdk\n')
    shutil.copyfile(cwd/'go.sum',mod.with_suffix('.sum'))
    go('mod','edit','-modfile',str(mod),'-replace=github.com/livekit/server-sdk-go/v2='+sdk.as_posix())
    go('build','-modfile',str(mod),'-mod=readonly','-trimpath','-o',str(Path(sys.argv[1]).resolve()),'.')
