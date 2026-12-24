# AniZen Teldrive 확장

AniZen에서 Teldrive 서버의 폴더와 동영상 파일을 탐색하고 에피소드로 재생하기 위한 확장입니다.

이 저장소는 **Teldrive 확장 하나만** 관리합니다. 확장 저장소 등록 및 APK 배포는 이 저장소의 `repo` 브랜치를 사용합니다.

## AniZen에 저장소 등록

아래 주소를 AniZen의 확장 저장소 추가 화면에 입력합니다.

```text
https://raw.githubusercontent.com/rule34kr/anizen-extensions/repo/index.min.json
```

현재 저장소 초기화 단계에서는 카탈로그가 비어 있을 수 있습니다. 빌드 및 배포가 완료되면 Teldrive 확장이 목록에 표시됩니다.

## 확장 설정

확장을 설치한 뒤 확장 설정에서 다음 값을 입력합니다.

| 설정 | 설명 |
|---|---|
| Teldrive API URL | Teldrive 서버의 API 기본 주소. 일반적으로 `https://호스트/api` 형식 |
| API key | Teldrive의 `X-Api-Key` 값 |
| Root folder ID | 선택 항목. 지정하면 해당 폴더를 탐색 시작 위치로 사용 |

API URL에는 `/api`까지 포함해야 합니다. 확장은 여기에 `/v1/files` 및 파일 콘텐츠 경로를 이어 붙입니다.

## 기능

- 드라이브 루트 또는 지정한 폴더의 하위 항목 탐색
- 폴더 및 동영상 파일 표시
- 파일명 검색
- 폴더 내부 동영상 파일을 에피소드로 수집
- Teldrive 콘텐츠 API를 통한 직접 재생
- 재생 요청에 `X-Api-Key` 인증 헤더 전달
- HTTP Range 요청은 플레이어와 Teldrive 서버가 처리

## 빌드 및 배포

확장 모듈은 Keiyoushi Extensions Gradle 플러그인 및 Extensions-lib v16을 사용합니다. GitHub Actions는 SalmanBappi 확장 소스 빌드 환경을 이용해 이 저장소의 Teldrive 모듈만 빌드하고, 결과 APK와 카탈로그를 `repo` 브랜치에 게시하도록 구성됩니다.

배포 workflow를 실행하기 전에 GitHub 저장소의 **Settings → Secrets and variables → Actions**에 다음 secrets를 등록해야 합니다.

- `SIGNING_KEY`: 서명용 JKS 파일의 Base64 문자열
- `ALIAS`: 키 별칭
- `KEY_STORE_PASSWORD`: keystore 비밀번호
- `KEY_PASSWORD`: 키 비밀번호

같은 서명 키를 계속 사용해야 AniZen에서 기존 설치본을 업데이트할 수 있습니다. 서명 키를 교체하면 기존 확장을 업데이트하지 못할 수 있습니다.

## 개발 상태

현재 소스는 초기 구현 단계입니다. 실제 Teldrive 서버를 통한 로그인/API 접근, 폴더 탐색, 검색, 동영상 Range 스트리밍 및 AniZen 설치·업데이트 검증이 완료되기 전까지 안정 버전으로 간주하지 않습니다. 암호화된 파일의 재생은 검증되지 않았습니다.

## 출처 및 라이선스

빌드 환경은 [SalmanBappi/sb-extensions-source](https://github.com/salmanbappi/sb-extensions-source)의 확장 빌드 구조를 참조합니다. 확장 API 및 공통 빌드 도구는 Keiyoushi 확장 생태계의 라이브러리를 사용합니다.

이 저장소의 라이선스와 원본 코드의 라이선스·저작권 표기는 관련 upstream 조건을 확인한 뒤 별도로 명시합니다.
