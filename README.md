# Bussblikk for Android

**[↓ Last ned APK – Bussblikk 0.2.0-test](https://github.com/trondtorsoe/bussblikk/releases/download/v0.2.0-test/Bussblikk-0.2.0-test.apk)**

For Android 12 eller nyere. Dette er en [testutgave](https://github.com/trondtorsoe/bussblikk/releases/tag/v0.2.0-test). Den er signert med en ny testnøkkel, så Android kan avvise den som oppdatering over versjon 0.1.0.

<img src="app/src/main/res/drawable-nodpi/app_icon.png" alt="Bussblikk-ikonet med en gul buss og en klokke" width="160">

Bussblikk er en gave til verden fra Trond Torsøe. Bussblikk er en uavhengig app. Sanntidsdata leveres av Entur.

**Én widget for tur og retur.** Se avgangene på Android-startskjermen. Sett for eksempel reisen til jobb før klokka 15 og reisen hjem fra klokka 15. I appen lager du reisene og kan også åpne avgangstavlen. Reiseoppsettet lagres på enheten.

## Legg til en reise og en widget

1. Åpne menyen øverst til høyre, velg **Ny reise** og søk etter en holdeplass eller stasjon, for eksempel Hallset i Trondheim eller Bergen stasjon.
2. Velg linjer og retninger. Gi reisen et navn, velg eventuelt en felles destinasjonstekst og sett tidsvindu i minutter.
3. Hold fingeren på en ledig plass på Android-startskjermen, åpne **Widgeter** og legg til **Bussblikk**.
4. Velg en lagret reise. Hvis du vil vise en annen reise senere på dagen, velger du også den og setter byttetiden. Ved midnatt starter første reise på nytt. Klokkeslettet følger telefonens tidssone.
5. Trykk **↻** for å hente ferske avganger. Vanlige oppdateringer, reisebytte og nedtoning kan bli forsinket av Android i bakgrunnen. Widgeten viser klokkeslett og tiden siden siste vellykkede henting. Den gir egne meldinger ved mislykket oppdatering og når det ikke finnes kommende avganger. Etter to minutter dempes gamle rader når widgeten får oppdatere. Du kan også velge å skjule dem.

Velg **Vis på forsiden** når du oppretter eller redigerer en reise. Alle lagrede reiser er tilgjengelige under **Reiser** i menyen.

Avgangene innenfor tidsvinduet vises på hver sin rad. Førstkommende vises også utenfor vinduet. Alt som ventes mindre enn 100 sekunder etter førstkommende, regnes med i første gruppe. Neste stopp, stopp igjen og kartlenke hentes for førstkommende når data finnes. Det vises et tidsstempel for kartposisjonen i appen. Stopptelling kan være et anslag.

## Bygg lokalt

Bruk JDK 17 eller nyere og Android SDK med API 35.

```sh
./gradlew assembleDebug
```

APK-en fra Gradle ligger i `app/build/outputs/apk/debug/`. Versjon 0.1.0 er et testbygg. Det omfatter tidsstyrt reisebytte, lokal lagring av reiser og sist hentede tavle. GPS-basert reisebytte og forsinkelsesgraf er ute av første bygg.

[Home Assistant-integrasjonen](https://github.com/trondtorsoe/sanntid-buss---ha-integrasjon) har eget repo. Inneholder data under [Norsk lisens for offentlige data (NLOD)](https://data.norge.no/nlod/no/2.0) tilgjengeliggjort av [Entur AS](https://developer.entur.no/apis/open). Applikasjonen filtrerer avganger og beregner forsinkelse fra dataene.


## Appoppdateringer

Bussblikk sjekker etter en nyere, stabil GitHub-utgivelse i bakgrunnen når appen åpnes. Fra appversjon 0.2.0 får brukeren spørsmål om å laste ned en nyere APK når den er tilgjengelig.

Publiser utgivelsen med en tagg på formen `v0.2.1` og last opp APK-en som `Bussblikk-0.2.1.apk`. Taggen og APK-filnavnet må stemme med appens `versionName`. Øk også `versionCode` og bruk samme app-ID og signeringsnøkkel som i den installerte versjonen.
