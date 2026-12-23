"""Private DNS stub for a dedicated AVD. Never modify the host DNS configuration."""
import socket,struct,time,pathlib,sys
name=b"\x0anexa-stage\x04test\x00"
def reply(data):
    if len(data)<17 or data[2]&0xf8 or data[4:6]!=b"\x00\x01":return None
    i=12
    while i<len(data) and 0<data[i]<64:i+=1+data[i]
    if i+5>len(data) or data[i]!=0:return None
    match=data[12:i+1].lower()==name
    found=match and data[i+1:i+5]==b"\x00\x01\x00\x01"
    header=struct.pack("!HHHHH",0x8180 if match else 0x8183,1,int(found),0,0)
    return data[:2]+header+data[12:i+5]+(b"\xc0\x0c\x00\x01\x00\x01\x00\x00\x00\x05\x00\x04\x0a\x00\x02\x02" if found else b"")
if __name__=="__main__":
    flag=pathlib.Path(sys.argv[1]).resolve()
    end=time.monotonic()+3600
    with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as dns:
        dns.bind(("127.0.0.1",53))
        dns.settimeout(1)
        with flag.open("x") as f:f.write("nexa-stage.test")
        try:
            while flag.exists() and time.monotonic()<end:
                try:data,addr=dns.recvfrom(1024)
                except socket.timeout:continue
                response=reply(data)
                if response and addr[0].startswith("127."):dns.sendto(response,addr)
        finally:
            if flag.exists() and flag.read_text()=="nexa-stage.test":flag.unlink()
