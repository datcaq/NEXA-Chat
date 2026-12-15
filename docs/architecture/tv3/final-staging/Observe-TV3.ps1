$ErrorActionPreference = 'Stop'
$project = 'nexa-tv3-closure-df54be8322'
$db = "$project-db-1"
$app = "$project-app-1"
if ((docker inspect $db --format '{{.Id}}') -ne '3ae14da1d4b5c382718ef3034c56f7a495148c9457df8fe7a54210cfa26bb7c5') { throw 'Verify DB identity again' }
if ((docker inspect $app --format '{{.Id}}') -ne '0a968162562bae2e074d282dbba3e583dd4cc46e96685e58dfa751587681cbd7') { throw 'Verify app identity again' }
[DateTime]::UtcNow.ToString('o')
docker inspect $app --format '{{.State.Health.Status}}'
$lines = docker logs --since 10m --tail 500 $app 2>&1
if ($LASTEXITCODE) { throw 'log read failed' }
foreach ($term in 'ERROR','WARN','requestId','connection.ready','subscription') {
    "$term hits=$(@($lines | Select-String -SimpleMatch $term).Count)"
}
@"
BEGIN READ ONLY;
SELECT 'direct',count(*),max(server_sequence) FROM direct_text_messages
 WHERE conversation_id='77b64da0-0460-4cf9-85f1-823109d3019e';
SELECT 'group',count(*),max(server_sequence) FROM group_candidate_text_messages
 WHERE conversation_id='5ca1ed98-e649-4f63-b703-902e461c4b61';
SELECT 'period',left(encode(sha256(convert_to(id::text,'UTF8')),'hex'),16),revision,ended_at IS NULL
 FROM group_candidate_membership_periods WHERE conversation_id='5ca1ed98-e649-4f63-b703-902e461c4b61';
SELECT 'linked',count(*),count(storage_purged_at) FROM media_candidate_uploads
 WHERE message_id IS NOT NULL AND conversation_id='77b64da0-0460-4cf9-85f1-823109d3019e';
COMMIT;
"@ | docker exec -i $db psql -XAtq -v ON_ERROR_STOP=1 -U nexa_staging -d nexa_day7_android_disposable
if ($LASTEXITCODE) { throw 'read-only snapshot failed' }
