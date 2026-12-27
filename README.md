# 서울집 Android

서울의 LH·SH 청년 공공임대 공고를 모으는 안드로이드 앱입니다. Android 8.0 이상에서 실행됩니다.

## 설치와 업데이트

1. [최신 배포](https://github.com/kimminseop0803/seoul-home/releases/latest)에서 `SeoulHome.apk`를 내려받아 설치합니다.
2. 설정에서 **새 공고 알림 받기**를 켜면 선택한 기관·유형·공급 대상에 맞는 새 공고를 알립니다. 수집은 기기의 배터리와 연결 상태에 따라 지연될 수 있습니다.
3. 새 버전이 있으면 앱 화면에 표시됩니다. **설정 → 앱 업데이트**에서 변경사항을 보고 APK를 받은 뒤, 안드로이드 설치 화면에서 승인합니다. 처음 앱 내부에서 설치할 때 Android가 서울집에 설치를 허용할지 묻습니다.

공고는 [LH 청약플러스](https://apply.lh.or.kr/)와 [SH 공사](https://www.i-sh.co.kr/main/lay2/program/S1T294C295/www/brd/m_241/list.do)에서 기기로 직접 수집합니다. 앱을 실행한 PC나 별도 백엔드는 필요 없습니다. 읽음·저장·조건 메모는 기기에 저장합니다.

## 다음 버전 배포

- `AndroidManifest.xml`의 `versionCode`를 올리고 `versionName`을 `1.0.1` 형식으로 지정합니다.
- JDK 21, Android SDK Platform 35, Build Tools 35.0.1, [jsoup 1.21.2](https://repo.maven.apache.org/maven2/org/jsoup/jsoup/1.21.2/jsoup-1.21.2.jar)를 준비합니다. 아래 Windows 빌드 예시에서 경로는 설치 위치에 맞춥니다.
- 기존 앱과 같은 비공개 키스토어와 `seoulhome` 별칭으로 서명합니다. 키스토어와 비밀번호는 저장소 밖에 보관합니다.
- GitHub Releases에서 해당 버전에 맞는 태그(예: `v1.0.1`)로 정식 Release를 발행합니다. 에셋 파일 이름을 `SeoulHome.apk`로 맞추면 앱에서 버전과 변경사항을 확인할 수 있습니다.

```powershell
# SEOULHOME_KEY_PASSWORD는 로컬 비밀 저장소에서 이 프로세스에 제공합니다.
./Build.ps1 -Jdk C:/jdk-21 -BuildTools C:/Android/Sdk/build-tools/35.0.1 `
  -AndroidJar C:/Android/Sdk/platforms/android-35/android.jar -Jsoup C:/libs/jsoup.jar `
  -KeyStore C:/private/seoulhome.p12 -OutputApk C:/release/SeoulHome.apk
```

[공고 수집 범위] 앱은 두 공사의 공개 모집 목록을 최근 90일 범위에서 살펴봅니다. 모집유형에 따라 누락 가능성이 있고, 날짜·월세·보증금이 첨부파일에만 있는 공고는 공식 공고문에서 확인할 수 있습니다. 소득 메모는 자격 심사에 사용하지 않습니다.

서드파티 HTML 파서는 MIT 라이선스를 따르는 [jsoup](https://jsoup.org/)입니다. 라이선스는 `assets/jsoup-LICENSE.txt`에 포함됩니다.
