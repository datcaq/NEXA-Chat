import unittest,yaml,ssl,sys,json
from pathlib import Path

class EmulatorNetwork(unittest.TestCase):
 def test_profile(self):
  root=Path(sys.argv[1])
  cfg=yaml.safe_load((root/'compose.yaml').read_text())
  svc=cfg['services']
  self.assertTrue(cfg['name'].startswith('nexa-day7-p0serv-'))
  self.assertFalse(svc['db'].get('ports'))
  self.assertEqual(set(svc['sfu']['ports']),{'127.0.0.1:37881:37881/tcp','127.0.0.1:37882:37882/udp'})
  self.assertEqual(set(svc['turn']['ports']),{'127.0.0.1:3478:3478/udp','127.0.0.1:5349:5349/tcp'})
  self.assertEqual(svc['sfu']['networks']['avdmedia']['ipv4_address'],'10.0.2.2')
  self.assertEqual(yaml.safe_load((root/'service.yaml').read_text())['rtc']['udp_port'],37882)
  for service in svc.values():
   for bind in service.get('ports',[]):self.assertTrue(bind.startswith('127.0.0.1:'))
  import socket
  ctx=ssl.create_default_context(cafile=str(root/'ca.pem'))
  for port,name in [(5349,'10.0.2.2'),(446,'nexa-stage.test')]:
   with socket.create_connection(('127.0.0.1',port),timeout=6) as sock,ctx.wrap_socket(sock,server_hostname=name) as tls:
    if port==5349:
     names=tls.getpeercert()['subjectAltName']
     self.assertIn(('IP Address','10.0.2.2'),names)
     self.assertIn(('DNS','10.0.2.2'),names)

if __name__=='__main__':unittest.main(argv=[sys.argv[0]])
