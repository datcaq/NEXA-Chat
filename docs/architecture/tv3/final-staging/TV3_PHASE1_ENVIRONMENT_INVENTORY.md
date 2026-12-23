# TV3 PHASE1 ENVIRONMENT INVENTORY

2026-12-15 · Windows Wi-Fi 192.168.1.17/24 via 192.168.1.1. Wi-Fi and CloudflareWARP Public. Firewall enabled. Compose nexa-tv3-closure-df54be8322 only. Day 7 on loopback 18443 excluded.

|Service|Container|Internal endpoint|
|---|---|---|
|proxy|08c1d35432623691498b9bb5b54228ddc1b874f04128c62e918939bf3a1f8db0|192.168.128.3:443|
|app|0a968162562bae2e074d282dbba3e583dd4cc46e96685e58dfa751587681cbd7|192.168.128.2:8080 and 192.168.144.3|
|db|3ae14da1d4b5c382718ef3034c56f7a495148c9457df8fe7a54210cfa26bb7c5|192.168.144.2:5432|

See inventory.txt for images, mounts, networks and initial start times. App later restarted in place. No Android device authorized via ADB.
