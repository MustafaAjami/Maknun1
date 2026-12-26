@echo off
chcp 65001 >nul
setlocal

echo ==================================================
echo   بناء تطبيق مَكنون - Maknun (APK)
echo ==================================================
echo.

REM 1. التحقق من Android SDK
if not defined ANDROID_HOME (
    if exist "%LOCALAPPDATA%\Android\Sdk" (
        set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
    )
)
if not defined ANDROID_HOME (
    echo [خطأ] لم يتم العثور على Android SDK في %LOCALAPPDATA%\Android\Sdk
    echo يرجى فتح المشروع في Android Studio مرة واحدة لإعداد المسار.
    pause
    exit /b 1
)
echo [OK] ANDROID_HOME = %ANDROID_HOME%

REM 2. التحقق من Java (استخدام JBR المدمج مع Android Studio تلقائياً)
if not defined JAVA_HOME (
    if exist "C:\Program Files\Android\Android Studio\jbr" (
        set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
    )
)
if defined JAVA_HOME (
    set "PATH=%JAVA_HOME%\bin;%PATH%"
    echo [OK] JAVA_HOME = %JAVA_HOME%
)

REM 3. تشغيل Gradle لبناء ملف APK
if exist "gradlew.bat" (
    echo.
    echo جارٍ البناء عبر gradlew.bat ...
    call gradlew.bat assembleDebug
) else (
    where gradle >nul 2>&1
    if %errorlevel%==0 (
        echo.
        echo جارٍ البناء عبر gradle ...
        call gradle assembleDebug
    ) else (
        echo.
        echo [تنبيه] لم يتم العثور على gradlew.bat أو gradle في النظام.
        echo الحل السريع: افتح هذا المجلد مرة واحدة في Android Studio وانتظر انتهاء Sync،
        echo أو ارفع المشروع إلى GitHub وسيتم بناء الـ APK تلقائياً عبر GitHub Actions.
        pause
        exit /b 1
    )
)

if %errorlevel% neq 0 (
    echo.
    echo [فشل البناء] يرجى مراجعة الرسالة أعلاه.
    pause
    exit /b 1
)

echo.
echo ==================================================
echo   تم بناء الـ APK بنجاح!
echo   المسار: app\build\outputs\apk\debug\app-debug.apk
echo ==================================================
if exist "app\build\outputs\apk\debug" (
    explorer "app\build\outputs\apk\debug"
)
pause
