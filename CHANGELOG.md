# Change Log in OS2korrespondance

All notable changes to the project MUST be documented in this file.

The format can be based on [Keep a Changelog](http://keepachangelog.com/)
and this project adheres to adher to [Semantic Versioning](http://semver.org/).

## [1.7.0] - 2026-12-18
Release 2026r3

### Added
- [KORRES-63](https://os2web.atlassian.net/browse/KORRES-63) Mulighed for at slette skabeloner
- [KORRES-39](https://os2web.atlassian.net/browse/KORRES-39) SOR integration
- [KORRES-64](https://os2web.atlassian.net/browse/KORRES-64) Begrænsning af adgang til post
- [KORRES-60](https://os2web.atlassian.net/browse/KORRES-60) Synlig visning af OS2korrespondance version
- [KORRES-61](https://os2web.atlassian.net/browse/KORRES-61) Opdeling af notifikationer
- [KORRES-62](https://os2web.atlassian.net/browse/KORRES-62) Alarm ved grå kvitteringer i Medcom-loggen
- [KORRES-40](https://os2web.atlassian.net/browse/KORRES-40) Konvertering til FHIR

### Changed
- CPR-opslag i sygesikringsregistret (SF0830) går via serviceplatform-broker. Keystore-opsætningen erstattes af broker-URL og API-nøgle
- Containeren kører som uid 1000 i stedet for root, og tidszonen sættes med `TZ` i stedet for `CONTAINER_TIMEZONE`
- Standard-heapen er hævet fra 256 MB til 1 GB og kan overstyres med `JAVA_OPTS`
- Største bilag er sænket fra 100 MB til 70 MB, så den færdige besked holder sig under MedComs grænse på 100 MB
- Mailafsendelsen kan konfigureres (port, protokol, STARTTLS, afsendernavn) og slås fra
- PDF-eksporten viser hele samtalen og bilagenes metadata

### Fixed
- [KORRES-65](https://os2web.atlassian.net/browse/KORRES-65) Modtagere, kategorier, forfatterroller og afsendere på Send besked sorteres alfabetisk
- [KORRES-55](https://os2web.atlassian.net/browse/KORRES-55) Automatisk sletning tager også ulæste, arkiverede og sendte beskeder
- [KORRES-57](https://os2web.atlassian.net/browse/KORRES-57) Overvågningsalarmen fra MedcomFileSync viser den egentlige årsag, når fillisten ikke kan hentes
- MedcomFileSync starter en ny logfil hver nat og beholder kun de seneste 31. Før stoppede logningen, når filen nåede 1 GB
- MedcomFileSync-installeren overskriver ikke længere en eksisterende appsettings.json
- Overvågningen giver ikke længere alarm om natten, når MedcomFileSync efter planen ikke kører. Stilletiden kan indstilles under administration
- En bruger med brugerrollen tildelt for flere lokationsnumre så kun én postkasse
- Ved flere forudindlæste bilag kunne et af dem mangle i den afsendte besked og i arkivpakken
- Samtidige API-uploads til samme gruppe kunne overskrive hinanden, og en fil med et navn, der allerede fandtes i gruppen, fik uploaden til at fejle
- Arkiv-PDF'en viser, hvilke filer der er vedhæftet beskeden
- Oprydningen af MedCom-loggen sletter også de store beskeder, der ligger i S3
- Beskeder til et ukendt lokationsnummer afvises med negativ kvittering
- Positive transportkvitteringer fra VANS-operatøren slettes i stedet for at give alarm
- De natlige job kører også den nat, sommertiden starter
- Et CPR-opslag overskriver ikke længere en modtager, brugeren selv har valgt. Patientfelterne står nu før modtageren

### Security
- Runtime-image er låst til Corretto 21.0.13.1.2 (CVE-2026-114938)
- Bouncy Castle er opgraderet til 1.87 og jsoup til 1.24.1 for kendte sårbarheder

## [1.6.0] - 2026-05-11
Release 2026r2

### Added
- [KORRES-38](https://os2web.atlassian.net/browse/KORRES-38) SSR integration
- [KORRES-57](https://os2web.atlassian.net/browse/KORRES-57) MedcomFileSync - overvågning
- [KORRES-55](https://os2web.atlassian.net/browse/KORRES-55) Mulighed for autoslet, som en indstilling
- [KORRES-56](https://os2web.atlassian.net/browse/KORRES-56) Mail-signatur, som indsættes automatisk og oprettes via info fra AD/rollekatalog

## [1.5.0] - 2026-03-23
Release 2026r1

### Added
- [KORRES-37](https://os2web.atlassian.net/browse/KORRES-37) Mulighed for at se hvilke beskeder, der er besvaret
- [KORRES-44](https://os2web.atlassian.net/browse/KORRES-44) Ændringer til notifikation (de røde tal)
- [KORRES-46](https://os2web.atlassian.net/browse/KORRES-46) Autosvar
- [KORRES-47](https://os2web.atlassian.net/browse/KORRES-47) Slette/flytte flere beskeder på én gang
- [KORRES-51](https://os2web.atlassian.net/browse/KORRES-51) Sortering af modtagere i alfabetisk orden og mulighed for at kunne søge på modtagere
- [KORRES-54](https://os2web.atlassian.net/browse/KORRES-54) Landingsside efter sendt besked

## [1.4.0] - 2025-11-20
Release 2025r3

### Added
- [KORRES-35](https://os2web.atlassian.net/browse/KORRES-35) Journalisering af vedhæftede filer
- [KORRES-52](https://os2web.atlassian.net/browse/KORRES-52) Modtag vedhæftede filer fra eksterntsystem

### Fixed
- [KORRES-50](https://os2web.atlassian.net/browse/KORRES-50) Uhensigsmæssig oprettelse af modtagere.
- [KORRES-53](https://os2web.atlassian.net/browse/KORRES-53) Filtrering på postkasser - Navn på postkasse skal stå i indbakkeoverskriften

## [1.3.0] - 2025-08-26  
Release 2025r2  

### Added
- [KORRES-33](https://os2web.atlassian.net/browse/KORRES-33) Advis ved nye beskeder
- [KORRES-41](https://os2web.atlassian.net/browse/KORRES-41) Advis/arkivering af negative kvitteringer
- [KORRES-42](https://os2web.atlassian.net/browse/KORRES-42) Mulighed for at skelne mellem lokationsnumre
- [KORRES-43](https://os2web.atlassian.net/browse/KORRES-43) Mulighed for at hente korrespondance som PDF

### Fixed
- [KORRES-17](https://os2web.atlassian.net/browse/KORRES-17) Mobil logud knap mangler
- [KORRES-9](https://os2web.atlassian.net/browse/KORRES-9) Mobil loggud knap mangler
- [KORRES-45](https://os2web.atlassian.net/browse/KORRES-45) Ændringer til visning af antal i Indbakken

  
## [1.2.0] - 2024-12-19  
Release 2025r1  
  
### Fixed
-[KORRES-19](https://os2web.atlassian.net/browse/KORRES-19)	Lægge kode på GitHub  
-[KORRES-26](https://os2web.atlassian.net/browse/KORRES-26)	Fejlmeddelelse ved log ud  
  
### Added  
-[KORRES-22](https://os2web.atlassian.net/browse/KORRES-22) CPR opslag  
-[KORRES-27](https://os2web.atlassian.net/browse/KORRES-27) Mailskabeloner  
-[KORRES-28](https://os2web.atlassian.net/browse/KORRES-28) Sortering i mails  
-[KORRES-29](https://os2web.atlassian.net/browse/KORRES-29) Patientens navn/cpr på oversigten  
-[KORRES-30](https://os2web.atlassian.net/browse/KORRES-30) Muligt udviklingsønske: Videresend besked  
-[KORRES-31](https://os2web.atlassian.net/browse/KORRES-31) Send mail: Fjern Patient Status  
-[KORRES-34](https://os2web.atlassian.net/browse/KORRES-34) Gør det muligt at slette mapper  

  
## [1.1.0] - 2024-12-19  
Release 2024r1  
  
### Added  
-[KORRES-20](https://os2web.atlassian.net/browse/KORRES-20) Sendebilledet skal ikke være forudfyldt med "øverste" modtager  
-[KORRES-10](https://os2web.atlassian.net/browse/KORRES-10) Mulighed for dybe links fra andre applikationer  
-[KORRES-15](https://os2web.atlassian.net/browse/KORRES-15) Mulighed for at vedlægge bilag  
-[KORRES-16](https://os2web.atlassian.net/browse/KORRES-16) Navn på modtager  
-[KORRES-23](https://os2web.atlassian.net/browse/KORRES-23) Auditlog ændringer i modtagerlisten  
-[KORRES-14](https://os2web.atlassian.net/browse/KORRES-14) Sletning af logs  
-[KORRES-32](https://os2web.atlassian.net/browse/KORRES-32) Sende internt  
 
  