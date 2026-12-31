[CmdletBinding()]
param([string]$Address, [ValidateSet('grant','check','revoke')][string]$Action='grant')
$ErrorActionPreference='Stop'
$package='com.otojeta.peugeot407'
$permission='android.permission.READ_LOGS'
$expectedSigner='ce3c6dc1a8b9143db7848d2f22b8e6344498a36cb82464a20da6f0f58172d07b'
$exitCode=1
function Invoke-KiwiAdb {
    param([string[]]$Parameters)
    $result=& $script:adbExe @Parameters
    if($LASTEXITCODE -ne 0){throw "ADB вернул ошибку $LASTEXITCODE. Проверь IP и подтверждение на экране магнитолы."}
    return ($result -join [Environment]::NewLine).Trim()
}
function Get-KiwiPackage {
    $info=Invoke-KiwiAdb -Parameters @('-s',$script:endpoint,'shell','dumpsys','package',$script:package)
    # Restrict all checks to the installed package, excluding other sections and hidden copies.
    $block=[regex]::Match($info,'(?ms)^[ \t]*Package \[com\.otojeta\.peugeot407\][^\r\n]*\r?\n.*?(?=^[ \t]*Package \[|^\S|\z)')
    $info=$block.Value
    $verMatch=[regex]::Match($info,'(?m)^\s*versionName=((?:1\.(?:8|9)\.\d+|2\.\d+\.\d+))\s*$')
    if(!$block.Success -or
       !$verMatch.Success -or
       $info -notmatch '(?m)^\s*android\.permission\.READ_LOGS\s*$'){
        throw 'Установи и открой «Eject» версии 2.0.0 (или 1.8.x/1.9.x) на магнитоле. Помощник работает только с этим пакетом и версией.'
    }
    $diagnostic.version=$verMatch.Groups[1].Value
    return $info
}
function Assert-KiwiSigner([string]$Info) {
    # Ignore APK/file checksums, signing history, and the short Java hash in PackageSignatures.
    $pattern='(?im)^[ \t]*(?:Signer(?: #\d+)?[ \t]+)?(?:(?:signing[ \t]+)?cert(?:ificate)?|signature)[ \t]+SHA-?256(?:[ \t]+(?:digest|fingerprint))?[ \t]*[:=][ \t]*(?<sha>(?:[0-9a-f]{2}:){31}[0-9a-f]{2}|[0-9a-f]{64})[ \t]*\r?$'
    $digests=[regex]::Matches($Info,$pattern)
    if($digests.Count -ne 1 -or ($digests[0].Groups['sha'].Value -replace ':','') -ne $script:expectedSigner){
        $diagnostic.reason='signer missing, ambiguous or mismatched'
        throw 'dumpsys package не подтвердил SHA-256 сертификата Eject. READ_LOGS не выдано.'
    }
    $diagnostic.signer='verified'
}
function Test-KiwiAccess([string]$Info) {
    # READ_LOGS is an install permission; never use another user's runtime block.
    $install=[regex]::Match($Info,'(?ms)^\s*install permissions:\s*\r?\n(?<body>.*?)(?=^\s*User \d+:|\z)')
    return $install.Success -and $install.Groups['body'].Value -match '(?m)^\s*android\.permission\.READ_LOGS:\s*granted=true\b'
}
function Invoke-KiwiProof {
    $nonce=[guid]::NewGuid().ToString('N').ToLowerInvariant()
    $null=Invoke-KiwiAdb -Parameters @('-s',$endpoint,'shell','log','-p','i','-t','Kiwi407Proof',$nonce)
    $reply=Invoke-KiwiAdb -Parameters @('-s',$endpoint,'shell','am','broadcast','--user',$profileId,'-n',"$package/.JournalProbeReceiver",'-a',"$package.CHECK_LOG",'--es','nonce',$nonce)
    $match=[regex]::Match($reply,'(?m)^Broadcast completed: result=-1, data="KIWI(?:178|180) uid=(?<uid>[0-9]+) pm=(?<pm>[01?]) self=(?<self>[01?]) flag=(?<flag>[01?]) gid=(?<gid>[01?]) proof=(?<proof>[01?])"\s*$')
    if(!$match.Success){
        $diagnostic.reason='receiver response missing or invalid'
        throw 'Eject не подтвердил проверку. Установи и открой версию 2.0.0 в текущем профиле и повтори check.'
    }
    foreach($field in @('uid','pm','self','flag','gid','proof')){$diagnostic[$field]=$match.Groups[$field].Value}
    if([long]$diagnostic.uid -lt 10000 -or [math]::Floor([long]$diagnostic.uid/100000) -ne [long]$profileId){
        $diagnostic.reason='receiver user mismatch'
        throw 'Ответ пришёл от другого профиля Android. Переключи профиль и повтори check.'
    }

}
$diagnostic=[ordered]@{version='2.0.0';user='?';pre='?';post='?';proof='?';reason='not completed'}
$connectedHere=$false
try {
    $adbExe=(Get-Command adb.exe -CommandType Application -ErrorAction SilentlyContinue|Select-Object -First 1).Source
    if(!$adbExe){throw 'Не найден adb.exe. Нужны Android Platform-Tools в PATH.'}
    if(!$Address){
        Write-Host 'На стоянке подключи компьютер и магнитолу к своей закрытой сети Wi-Fi. В заводских настройках магнитолы введи 9955.'
        $Address=Read-Host 'Введи только IP магнитолы без порта'
    }
    $Address=$Address.Trim()
    $ip=$null
    if($Address -notmatch '^(?:10\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01])|192\.168)\.\d{1,3}\.\d{1,3}$' -or
       ![System.Net.IPAddress]::TryParse($Address,[ref]$ip) -or $ip.ToString() -ne $Address){
        throw 'Нужен локальный IPv4 магнитолы, например 192.168.43.82.'
    }
    $endpoint=$Address+':5555'
    Write-Host "Подключение к $endpoint. Разреши подключение только своего компьютера на магнитоле."
    $devices=Invoke-KiwiAdb -Parameters @('devices')
    $escaped=[regex]::Escape($endpoint)
    if($devices -notmatch ('(?m)^'+$escaped+'\s+')){
        $reply=Invoke-KiwiAdb -Parameters @('connect',$endpoint)
        $connectedHere=$reply -match ('(?m)^connected to '+$escaped+'\s*$')
        if(!$connectedHere -and $reply -notmatch ('(?m)^already connected to '+$escaped+'\s*$')){
            throw "ADB не подтвердил подключение к $endpoint."
        }
        Write-Host $reply
    }
    $ready=$false
    for($n=0;$n -lt 15;$n++){
        $devices=Invoke-KiwiAdb -Parameters @('devices')
        if($devices -match ('(?m)^'+[regex]::Escape($endpoint)+'\s+device\b')){$ready=$true;break}
        Start-Sleep -Seconds 1
    }
    if(!$ready){throw 'Магнитола не подтвердила подключение. Проверь сеть и запрос на экране.'}
    $device=Invoke-KiwiAdb -Parameters @('-s',$endpoint,'shell','getprop','ro.product.device')
    $firmware=Invoke-KiwiAdb -Parameters @('-s',$endpoint,'shell','getprop','ro.car.ota_version')
    if($device -ne 'rk3566_s' -or $firmware -notmatch '^CTC01_P01_'){
        throw 'Не удалось подтвердить магнитолу CTC01_P01 rk3566_s. Команды изменения разрешений не отправлены.'
    }
    Write-Host "$device  $firmware  Eject 407"
    $profileId=Invoke-KiwiAdb -Parameters @('-s',$endpoint,'shell','am','get-current-user')
    if($profileId -notmatch '^\d+$'){throw 'Не удалось определить активный профиль Android.'}
    $path=Invoke-KiwiAdb -Parameters @('-s',$endpoint,'shell','pm','path','--user',$profileId,$package)
    if($path -notmatch '^package:'){throw 'В текущем профиле нет Eject 407.'}
    Write-Host "Профиль Android $profileId. Проверяю $package."
    $granted=Test-KiwiAccess (Get-KiwiPackage)
    $diagnostic.user=$profileId
    $diagnostic.pre=[int]$granted
    $diagnostic.post=[int]$granted
    Invoke-KiwiProof
    foreach($name in @('pm','self','flag','gid','proof')){$diagnostic["before_$name"]=$diagnostic[$name]}
    if($Action -eq 'grant' -and $diagnostic.pm -ne '1' -and
       ($diagnostic.pm -ne '0' -or $diagnostic.self -ne '0' -or $diagnostic.flag -ne '0')){
        $diagnostic.reason='inconsistent grant state'
        throw 'Проверки права расходятся. Повторно право не выдаю. Сохрани отчёт, останови Eject в настройках Android и снова открой.'
    }
    if($diagnostic.pm -eq '1'){$granted=$true}
    if($diagnostic.pm -eq '0'){$granted=$false}
    if($Action -ne 'check' -and $granted -ne ($Action -eq 'grant')){
        if($Action -eq 'grant'){
            Write-Host 'READ_LOGS даёт приложению широкий доступ к системному журналу Android. Eject проверяет теги CAN и тестовые метки.'
            $prompt='Выдать READ_LOGS приложению Eject 407'
        }else{$prompt='Отозвать READ_LOGS у приложения Eject 407'}
        if((Read-Host "$prompt на $endpoint (y = да)") -ne 'y'){ $diagnostic.reason='cancelled'; throw 'Отменено.'}
        if($Action -eq 'grant'){Assert-KiwiSigner (Get-KiwiPackage)}
        $pmReply=Invoke-KiwiAdb -Parameters @('-s',$endpoint,'shell','pm',$Action,'--user',$profileId,$package,$permission)
        if($pmReply -match '(?im)error|exception|failure|denied'){throw 'Android отклонил изменение READ_LOGS.'}
        $granted=Test-KiwiAccess (Get-KiwiPackage)
        $diagnostic.post=[int]$granted
        Start-Sleep -Milliseconds 1300
        Invoke-KiwiProof
    }
    if($Action -eq 'revoke' -and $diagnostic.pm -eq '0' -and $diagnostic.self -eq '0'){
        $diagnostic.reason='revoked'; $exitCode=0
        Write-Host 'У Eject нет разрешения READ_LOGS.'
    }elseif($Action -ne 'revoke' -and $diagnostic.gid -ne '0' -and $diagnostic.proof -eq '1' -and $diagnostic.pm -eq '1' -and $diagnostic.self -eq '1'){
        $diagnostic.reason='fresh journal marker confirmed'; $exitCode=0
        Write-Host 'Eject подтвердил чтение свежей записи журнала в текущем профиле. Проверь кадры CAN после изменения обдува на стоянке.'
    }elseif($diagnostic.pm -ne $diagnostic.self -or ($diagnostic.pm -eq '1' -and $diagnostic.gid -eq '0')){
        $diagnostic.reason='process mismatch'
        Write-Host 'Состояние процесса расходится с правами пакета. На стоянке закрой Eject через настройки Android, открой заново и проверь ещё раз.'
    }elseif($diagnostic.pm -eq '0'){
        $diagnostic.reason='not granted in active profile'
        Write-Host 'В активном профиле Android право не подтверждено. Сохрани отчёт помощника.'
    }else{
        $diagnostic.reason='marker not confirmed'
        Write-Host 'Право у Eject есть. Чтение метки ADB не подтверждено. Сохрани отчёт помощника.'
    }
} catch {
    $exitCode=1
    if($diagnostic.reason -eq 'not completed'){$diagnostic.reason='check failed before proof'}
    Write-Host $_.Exception.Message -ForegroundColor Red
} finally {
    try {
        $lines=foreach($entry in $diagnostic.GetEnumerator()){ "$($entry.Key)=$($entry.Value)" }
        $lines | Set-Content -LiteralPath (Join-Path $PSScriptRoot 'Kiwi-ADB-diagnostic.txt') -Encoding UTF8
        Write-Host 'Результат сохранён в Kiwi-ADB-diagnostic.txt рядом с помощником.'
    } catch { $exitCode=1; Write-Host 'Не удалось сохранить диагностический отчёт рядом с помощником.' }

    if($connectedHere){
        try {
            $reply=Invoke-KiwiAdb -Parameters @('disconnect',$endpoint)
            if($reply -match '(?i)failed|error|cannot'){throw $reply}
        } catch { $exitCode=1; Write-Host $_.Exception.Message -ForegroundColor Red }
    }
    Write-Host 'Важно! На магнитоле введи 99550 в том же меню, чтобы выключить ADB по сети. Отключение ПК не закрывает порт.' -ForegroundColor Yellow
}
exit $exitCode

