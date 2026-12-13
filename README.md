# CloudStream Plugin Starter

Ek kaam karta `.cs3` plugin project — CloudStream 4 ke official extension structure par based.

Isme **Open Archive** provider hai jo archive.org ka public-domain catalog dikhata hai — 30k+ films, classic TV, animation. Ye full working provider hai, sirf demo nahi; as-is use kar sakte ho.

## Requirements

- Android Studio (JDK 17 bundled) ya JDK 17 + Android SDK 34
- Internet (pehli build par Gradle + dependencies download hongi)

## Build

```bash
./gradlew make
```

Output:

```text
OpenArchive/build/OpenArchive.cs3
```

Repo index (GitHub par host karne ke liye):

```bash
./gradlew makePluginsJson
# output: build/plugins.json
```

Phone/TV connected ho to direct deploy:

```bash
./gradlew deployWithAdb
```

## Install (Option B — GitHub repo)

### 1. GitHub repo banao

GitHub par naya repo banao (public), phir:

```bash
cd cs-plugin-starter
git init
git add .
git commit -m "Open Archive plugin"
git branch -M main
git remote add origin https://github.com/moviedownload9092-code/openarchive-cloudstream.git
git push -u origin main
```

### 2. Action khud build karega

`.github/workflows/build.yml` har push par:

- `.cs3` build karta hai
- `plugins.json` banata hai
- dono ko **`builds` branch** mein publish karta hai

Pehli baar: repo → **Actions** tab → workflow ka green hona check karo.
URL `GITHUB_REPOSITORY` se automatic banta hai, isliye `setRepo()` edit karne ki zaroorat nahi.

Manual build chahiye to:

```bash
GITHUB_REPOSITORY=moviedownload9092-code/openarchive-cloudstream ./gradlew make makePluginsJson
# .cs3 files + plugins.json ko builds branch mein push karo
```

### 3. repo.json

Repo URL already set hai:

```json
{
  "name": "Open Archive — CloudStream Repo",
  "description": "Internet Archive public-domain catalog for CloudStream",
  "manifestVersion": 1,
  "pluginLists": [
    "https://raw.githubusercontent.com/moviedownload9092-code/openarchive-cloudstream/builds/plugins.json"
  ]
}
```

Agar repo rename karo to `pluginLists` ka URL update karke commit + push karo.

### 4. CloudStream mein add karo

Settings → Plugins → Add repository:

```text
https://raw.githubusercontent.com/moviedownload9092-code/openarchive-cloudstream/main/repo.json
```

Plugin install karo → Providers mein **Open Archive** dikhega.

### Local test (USB)

```bash
./gradlew deployWithAdb
```

`.cs3` ko `/storage/emulated/0/Cloudstream3/plugins/` mein push karta hai.

## Features

- **6 curated rows:** Feature Films, Silent Films, Animation, Classic TV, Sci-Fi, Horror
- **Pagination** — home rows aur search dono page-wise chalti hain
- **Series support** — ek item mein multiple videos hon to episodes ban jate hain
  (`S01E01`, `Season 1 Episode 2`, `1.01`, `301_Title` naming handle hoti hai)
- **Quality detection** — archive `height` field ya filename se (360p–2160p)
- **Subtitles** — `.srt` / `.vtt` files automatically attach hoti hain
- **Duplicate formats dedupe** — `.ia.mp4`, `_512kb.mp4`, same content ke variants ek hi link

## Apna provider kaise banaye

`OpenArchiveProvider.kt` mein sirf 4 methods change karne hain:

| Method | Kaam | Vega side |
|---|---|---|
| `getMainPage()` | home rows | `catalog.js` |
| `search()` | search | catalog/search function |
| `load()` | details, poster, plot, episodes | `meta.js` |
| `loadLinks()` | playback links | `stream.js` |

Useful helpers:

- HTTP: `app.get(url)` / `app.post(url, data = ...)`
- HTML: `.document`, `select()`, `selectFirst()`
- JSON: `tryParseJson<T>(text)`
- Known host extract: `loadExtractor(url, subtitleCallback, callback)`
- Link: `newExtractorLink(source, name, url) { quality = ...; referer = ... }`

Naya provider add karne ke liye:

1. `OpenArchive` folder copy karo, naam badlo
2. `build.gradle.kts` mein `version` aur description badlo
3. package aur class names rename karo
4. `OpenArchivePlugin.kt` mein naya provider register karo

## Note

- `local.properties` machine-specific hota hai (Android Studio khud bana deta hai). Isko git mein commit mat karo.
- Repo **public** rakho — private repo ke raw URLs CloudStream mein auth fail karte hain.
- Plugin ke andar network + app permissions hote hain — sirf apna ya trusted code install karo.
- Provider sirf legal/public-domain content par hai. Apni site ke terms aur copyright respect karo.
