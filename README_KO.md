# 에이닷올 DroidPod (AdotModuBridge) — Android 12용

SK텔레콤 **에이닷올 - 모두의 AI**(`https://all.adot.ai/modu/home`)를 갤럭시 휴대폰(Android 12, SM-A315N 등)에서
**DroidPod의 접근성 자동화가 인식·조작하기 쉬운 앱 형태**로 감싼 WebView 브리지 앱입니다.

- 앱 이름: **에이닷올 DroidPod**
- 패키지: `com.eal.adotmodubridge`
- 버전: `1.0.0` (versionCode 1)
- minSdk 26 / targetSdk 34 / compileSdk 34 — **Android 12(SDK 31) 완벽 호환**
- 빌드 조합: Android Gradle Plugin **8.5.2** + Kotlin **1.9.24** + Gradle **8.7** + JDK **17**
  (DroidPodCallTTS 프로젝트에서 GitHub Actions 빌드 성공이 확인된 조합과 동일)

---

## 1. 주요 기능

### 1) WebView (기본 페이지 `https://all.adot.ai/modu/home`)
- `javaScriptEnabled`, `domStorageEnabled`, `databaseEnabled` 사용, `mixedContentMode = NEVER_ALLOW`
- `CookieManager` 영구 쿠키 + `setAcceptThirdPartyCookies(webView, true)` + 종료/백그라운드 시 `flush()`
- User-Agent 에서 `; wv` 를 제거해 일반 모바일 Chrome UA 형태로 보정
- `setSupportMultipleWindows(true)` + `onCreateWindow` 로 팝업(새 창)을 앱 안 오버레이 WebView 로 제어
- 작업 중 화면 꺼짐 방지: `FLAG_KEEP_SCREEN_ON` (기본 ON, `화면유지` 버튼으로 토글, 설정 저장)
- 모든 http/https 외부 앱 스킴(`tel:`, `mailto:`, `intent:`, 앱 딥링크 등)은 외부 앱으로 연결

### 2) DroidPod 접근성 자동 보강 JS (`app/src/main/assets/a11y_inject.js`)
- 페이지 로드 완료(`onPageFinished`) 시 주입 + `MutationObserver`(250ms debounce)로 동적 SPA DOM 감시
- 버튼·링크·입력창·`[contenteditable]`에 누락된 `aria-label` / `role` / `tabindex` 자동 보강
  - 아이콘 버튼은 `title` → `img alt` → `svg title` → `data-*` → 표시 텍스트 → 부모 힌트 순으로 라벨 추정
- 마지막 AI 응답 텍스트를 추정해 `window.DroidPodBridge.onLastResponse(text)` 로 네이티브에 전달
  - 1순위: `main .modu-message-list__flow` (에이닷올 실제 응답 본문 블록)
  - 2순위: `[data-role="assistant"]` 등 assistant 역할 블록
  - 3순위: 사용자 버블(`.modu-user-bubble`)·시간·역할표시를 제외한 메시지 블록
- **입력값·응답값을 console 이나 로그에 남기지 않습니다.** 외부로 데이터를 전송하지 않습니다.

### 3) 네이티브 컨트롤 바 (고정 resource-id + 한글 contentDescription)
SPA 입력창이 DroidPod `setText`/IME에 잘 먹지 않아도, **하단 네이티브 입력창에 질문을 적고 [전송]을 누르면
JS가 에이닷올 페이지의 입력창에 값을 주입하고 전송 버튼을 자동 클릭**합니다.

### 4) 딥링크 `adotmodu://`
```
adotmodu://open?url=https://all.adot.ai/modu/home&prompt=질문&send=1
```
- `url`: 생략 시 `https://all.adot.ai/modu/home`. **`adot.ai` 및 그 하위 도메인(`all.adot.ai` 등)의 https 주소만 허용**
  (그 외 주소는 `오류: 허용되지 않은 주소입니다` 표시 후 무시 — 오픈 리다이렉트 방지). `http` 는 `https` 로 승격.
- `prompt`: 질문(최대 4000자). 하단 `input_prompt` 에도 채워집니다.
- `send=1`(또는 `true`): 페이지 준비 후 자동 주입·전송. 실패하면 `input_prompt` 에 질문을 채워 둔 채
  `txt_status` 에 `오류: ...` 를 표시합니다. `send` 생략 시에는 `input_prompt` 에만 채워 두고 [전송] 버튼을 기다립니다.

---

## 2. 프로젝트 구조

```
AdotModuBridge/
├─ .github/workflows/build-apk.yml        ← GitHub Actions 자동 APK 빌드 (숨김 폴더)
├─ settings.gradle.kts
├─ build.gradle.kts
├─ gradle.properties
├─ .gitignore
├─ README_KO.md
└─ app/
   ├─ build.gradle.kts
   ├─ proguard-rules.pro
   └─ src/main/
      ├─ AndroidManifest.xml
      ├─ assets/a11y_inject.js             ← 접근성 보강 + 응답 추출 + 주입/전송 스크립트
      ├─ java/com/eal/adotmodubridge/MainActivity.kt
      └─ res/
         ├─ layout/activity_main.xml
         ├─ drawable/{bg_input,bg_top_button,bg_send_button,bg_neutral_button,ic_launcher_foreground}.xml
         ├─ mipmap-anydpi-v26/{ic_launcher,ic_launcher_round}.xml
         └─ values/{colors,strings,themes}.xml
```

> **중요:** `.github` 는 숨김 폴더입니다. ZIP 안에 `.github/workflows/build-apk.yml` 이 들어 있으니
> 압축을 풀 때 숨김 파일 포함으로 풀어야 합니다(맥: `Cmd+Shift+.` 로 숨김 표시, Windows: 탐색기 보기 → 숨긴 항목).

---

## 3. 빌드 방법 (GitHub Actions 자동 APK 빌드)

이 프로젝트에는 `gradle-wrapper.jar` 가 없습니다. 워크플로가 Gradle 8.7 / JDK 17 / Android SDK 34 를 직접 설치해
`gradle --no-daemon --stacktrace assembleDebug` 로 빌드합니다.

1. GitHub 에 새 저장소(예: `AdotModuBridge`)를 만듭니다.
2. 이 폴더의 **모든 파일을 저장소 루트에 바로** 올립니다. (ZIP 파일이 아니라 압축을 푼 내용물)
   - 웹 업로드: 저장소 → **Add file → Upload files** 로 `app`, `build.gradle.kts`, `settings.gradle.kts`,
     `gradle.properties`, `README_KO.md`, `.gitignore` 를 올리고, `.github` 폴더는 숨김 폴더라 웹 드래그가 안 될 수 있으니
     **git 명령으로 올리는 것을 권장**합니다.
   ```bash
   git init
   git add -A          # .gitignore 때문에 .github 는 포함됩니다 (숨김 폴더지만 git 은 추적)
   git commit -m "에이닷올 DroidPod v1.0.0"
   git branch -M main
   git remote add origin https://github.com/<계정>/AdotModuBridge.git
   git push -u origin main
   ```
3. 저장소 **Actions** 탭 → **Build Debug APK** → **Run workflow** (`workflow_dispatch`) 를 누르거나 push 하면 빌드가 시작됩니다.
4. 빌드가 끝나면 해당 실행 화면 하단 **Artifacts** 에서 **`AdotModuBridge-debug-apk`** 를 내려받습니다.
   - ZIP 안에 `app-debug.apk` 가 들어 있습니다.
5. 휴대폰에 `app-debug.apk` 를 복사해 설치합니다.
   - **설정 → 애플리케이션 → 출처를 알 수 없는 앱 설치 허용**(파일 관리자/드라이브 등)을 켠 뒤 설치

### 로컬 빌드(선택)
JDK 17 + Android SDK 34 가 있다면 프로젝트 루트에서:
```bash
gradle --no-daemon assembleDebug
# 결과: app/build/outputs/apk/debug/app-debug.apk
```

---

## 4. DroidPod 제어 가이드 — 고정 resource-id

DroidPod 접근성 트리에서 보이는 ID 는 `com.eal.adotmodubridge:id/<이름>` 형태입니다(예: `com.eal.adotmodubridge:id/btn_send`).

### 상단 컨트롤 바 (얇은 바)

| resource-id | 표시 텍스트 | contentDescription | 동작 |
| --- | --- | --- | --- |
| `btn_home` | 홈 | 홈 | `https://all.adot.ai/modu/home` 으로 이동 |
| `btn_back` | 뒤로 | 뒤로 | WebView 뒤로가기 (없으면 `첫 페이지입니다`) |
| `btn_reload` | 새로고침 | 새로고침 | 현재 페이지 새로고침 |
| `btn_keep_screen` | `화면유지 ON` / `화면유지 OFF` | 표시 텍스트와 동일 | 화면 꺼짐 방지 토글(설정 저장) |
| `btn_open_external` | 브라우저 | 브라우저 | 현재 URL 을 외부 Chrome 으로 열기 |
| `txt_status` | 상태 한 줄 | 상태 한 줄 | 아래 상태값 표시 |

### 하단 네이티브 입력 바

| resource-id | 표시/힌트 | contentDescription | 동작 |
| --- | --- | --- | --- |
| `input_prompt` | 힌트 `에이닷올에 보낼 질문 입력` | 질문 입력창 | 네이티브 `EditText` — 여기에 질문을 입력(`setText`) |
| `btn_send` | 전송 | 전송 | `input_prompt` 의 질문을 페이지 입력창(`textarea.modu-chat-input__field` 등)에 주입 후 전송 버튼 클릭(안 되면 Enter) |
| `btn_read_reply` | 응답읽기 | 응답읽기 | 마지막 AI 응답 추출 → 클립보드 복사 + `txt_last_reply` 표시 |

### 마지막 응답 접힘 영역 (`btn_read_reply` 가 표시)

| resource-id | 표시 | 동작 |
| --- | --- | --- |
| `txt_last_reply` | 마지막 응답 본문 | `readText` 로 바로 읽기 (최대 60,000자, 초과 시 말미 생략 표시) |
| `btn_reply_copy` | 복사 | `txt_last_reply` 내용을 클립보드로 복사 (`복사됨`) |
| `btn_reply_close` | 닫기 | 응답 영역 접기 |
| `reply_panel` | — | 응답 영역 컨테이너 (`visibility=gone` → 표시 시 `visible`) |

### 팝업(새 창) 영역
| resource-id | 표시 | 동작 |
| --- | --- | --- |
| `btn_popup_close` | 팝업 닫기 | 팝업 WebView 닫기 |
| `popup_container` | `새 창 (팝업)` | 동일 도메인 팝업/새 창 오버레이 |

### `txt_status` 상태값

| 값 | 의미 |
| --- | --- |
| `로딩 중` | 페이지 로드 시작 |
| `준비됨` | 페이지 로드 + JS 주입 완료 (딥링크 `send` 미지정 시 `준비됨 · 질문을 확인한 뒤 [전송]을 눌러 주세요`) |
| `전송 중` | 전송 시도 중(잠깐 표시) |
| `전송됨` | 페이지 입력창 주입 + 전송 성공, `input_prompt` 비움 |
| `복사됨` | 마지막 응답을 클립보드로 복사 + `txt_last_reply` 표시 |
| `오류: ...` | 실패 — 뒤에 사유 표시 (예: `오류: 허용되지 않은 주소입니다`, `오류: 읽을 응답이 없습니다`, `오류: 에이닷올 입력창을 찾지 못했습니다`) |
| `외부 브라우저로 열었습니다` | 외부 Chrome 으로 열기 완료 |
| `Google 로그인 차단 안내` | Google 로그인 페이지를 가로채 안내 창 표시 |

---

## 5. 딥링크 규격 (`adotmodu://`)

```
adotmodu://open?url=<인코딩된 https 주소>&prompt=<인코딩된 질문>&send=1
```

| 파라미터 | 필수 | 설명 |
| --- | --- | --- |
| (host) `open` | 권장 | `adotmodu://` 스킴이면 host 무관하게 처리 |
| `url` | 선택 | 기본값 `https://all.adot.ai/modu/home`. **`adot.ai` / `*.adot.ai` 의 https 만 허용** |
| `prompt` | 선택 | 질문 텍스트(최대 4000자). 하단 `input_prompt` 에 채워짐 |
| `send` | 선택 | `1` 또는 `true` 이면 페이지 준비 후 자동 전송. 그 외에는 `input_prompt` 에만 채움 |

예시 (adb):
```bash
adb shell am start -a android.intent.action.VIEW \
  -d "adotmodu://open?url=https%3A%2F%2Fall.adot.ai%2Fmodu%2Fhome&prompt=%EC%98%A4%EB%8A%98%20%EC%84%9C%EC%9A%B8%20%EB%82%A0%EC%94%A8%20%EC%95%8C%EB%A0%A4%EC%A4%98&send=1"
```
- 앱이 이미 열려 있으면 `onNewIntent` 로 처리합니다(`launchMode=singleTop`).
- 같은 페이지가 이미 `준비됨` 상태면 페이지를 다시 부르지 않고 바로 질문을 주입합니다.
- 자동 전송이 실패하면 `input_prompt` 에 질문이 남아 있고 `txt_status` 에 `오류: ...` 가 표시됩니다.
  이때 DroidPod 가 `btn_send` 를 한 번 더 눌러 재시도할 수 있습니다.

---

## 6. 페이지 JS 브리지 API (참고 — DroidPod는 버튼만 누르면 됨)

| JS 쪽 | 방향 | 설명 |
| --- | --- | --- |
| `window.DroidPodBridge.onPageReady(url)` | 페이지 → 앱 | 페이지 로드 + 스크립트 준비 완료 |
| `window.DroidPodBridge.onSendResult(json)` | 페이지 → 앱 | `{ok, code, message}` — 전송 결과 |
| `window.DroidPodBridge.onLastResponse(text)` | 페이지 → 앱 | 추정된 마지막 AI 응답 텍스트 |
| `window.AdotModuBridge.sendPrompt(text)` | 앱 → 페이지 | 입력창 주입 + 전송 (비동기, 결과는 `onSendResult`) |
| `window.AdotModuBridge.readLastReply()` | 앱 → 페이지 | `{ok, text, responding, count}` JSON 문자열 반환 |
| `window.AdotModuBridge.getLastReply()` | 앱 → 페이지 | `{text, responding, count, url}` 객체 |

- `sendPrompt` 결과 코드: `sent`(성공), `empty`(빈 질문), `no_input`(입력창 없음), `send_failed` / `enter_failed`(전송 실패)
- 실제 에이닷올 DOM 기준 셀렉터:
  - 입력창: `textarea.modu-chat-input__field` (aria-label `메시지 입력창 ...`)
  - 전송 버튼: `button.modu-chat-input__send` (aria-label `전송 버튼`, 입력 전에는 disabled)
  - 응답 중지 버튼: aria-label `응답 중지 버튼` → 응답 중 여부 판별에 사용
  - 응답 본문: `main .modu-message-list__flow`
  - 사용자 말풍선: `.modu-user-bubble__text`

---

## 7. Google 로그인 주의사항

에이닷올에서 **Google 로그인**을 누르면 `accounts.google.com` 으로 이동합니다.
Google 은 임베디드 WebView(앱 내 브라우저)에서의 로그인을 보안 정책상 차단(`disallowed_useragent`)하므로,
이 앱은 `accounts.google.com` / `accounts.youtube.com` / `myaccount.google.com` / `consent.google.com` 으로의
이동을 가로채 아래 안내 창을 띄웁니다.

- **[외부 브라우저로 열기]**: 현재 Google 로그인 주소를 Chrome 으로 엽니다. Chrome 에서 로그인을 마친 뒤 이 앱으로 돌아오세요.
- **[취소]**: 로그인을 취소합니다.
- 상단 **브라우저** 버튼(`btn_open_external`)으로 현재 에이닷올 주소를 언제든 Chrome 에서 열 수 있습니다.
- 참고: WebView 와 외부 Chrome 은 쿠키 저장소가 달라서, 외부 브라우저에서 로그인한 세션이 이 앱 WebView 로 자동 이전되지는 않습니다.
  에이닷올은 로그인 없이도 대화가 가능하며, 로그인이 꼭 필요한 기능은 외부 브라우저(Chrome)에서 사용하는 것이 안전합니다.

---

## 8. 알려진 한계

- 에이닷올은 Nuxt 기반 SPA 라서 내부 화면 이동 시 `onPageFinished` 가 다시 오지 않습니다. 이때는 JS 의 `MutationObserver` 와
  `history.pushState/replaceState` 래핑이 접근성 보강과 응답 추적을 이어 갑니다.
- 응답이 템플릿 카드(iframe `srcdoc`)로만 표시되는 경우, 카드 안의 글자는 `txt_last_reply` 에 포함되지 않을 수 있습니다
  (일반 텍스트 응답은 `main .modu-message-list__flow` 에서 정확히 추출됩니다).
- 응답 스트리밍 중에는 `onLastResponse` 를 호출하지 않고, 응답이 끝난 뒤(`응답 중지 버튼`이 사라진 뒤)에만 전달합니다.
  [응답읽기] 는 응답 중에도 현재까지의 마지막 응답을 읽습니다.
- 이 앱은 에이닷올 페이지를 표시·조작할 뿐, 어떤 계정 정보도 수집·전송하지 않습니다.
