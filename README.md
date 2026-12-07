# Проводник (provodnik)

Файловый менеджер: показывает файлы с `/sdcard` и **даёт выбрать приложение**, которым открыть файл.
Если подходящего приложения нет — предлагает, что установить (Play Маркет / F-Droid).

**APK:** [`dist/provodnik.apk`](dist/provodnik.apk) · 45 КБ · versionCode 1 · minSdk 26 · targetSdk 34

<img src="dist/preview.png" width="420" alt="иконка на светлом фоне в трёх размерах">

## Как работает выбор приложения

1. Тап по файлу → `queryIntentActivities(ACTION_VIEW, mime)` по MIME из расширения.
2. Диалог «чем открыть «файл»»: все подходящие приложения с иконками и пакетами
   + «Системный выбор» (`Intent.createChooser`) + «Поделиться файлом».
3. Файл отдаётся по `content://app.files.files/f/...` через собственный `ContentProvider`
   (`FilesProvider`), с `FLAG_GRANT_READ_URI_PERMISSION` — без AndroidX и без XML-путей.
4. Если список пуст — диалог «нечем открыть .pdf» с подсказкой по формату
   (PDF-читалка, видеоплеер, архиватор, офисный пакет, читалка книг, редактор…) и кнопками
   «Play Маркет» / «F-Droid» / «поделиться».

## Остальное

- Список файлов: папки сначала, сортировка по имени / дате / размеру, скрытые файлы по желанию.
- Поиск внутри папки, хлебные крошки пути, «‹» на уровень выше.
- Долгое нажатие: открыть с помощью…, поделиться, переименовать, удалить, свойства.
- Доступ: `MANAGE_EXTERNAL_STORAGE` (Android 11+) или `READ_EXTERNAL_STORAGE` (Android 8–10);
  без него — экран с кнопкой «разрешить доступ».

## Сборка

Как и у «Папок»: без Gradle и `aapt2`, всё вручную (arm64).

```sh
sh build.sh                      # -> build/provodnik.apk
```

`javac` → `d8` → `tools/axml.py` (бинарный манифест) → `tools/arsc.py` (`resources.arsc` с иконкой,
без сжатия и с выравниванием 4) → `tools/icon.py` (иконка) → `apksigner`.
Тулчейн: `/root/android-sdk` (platform 35, build-tools 34).

## Ограничения

- Читает только общую память (`/sdcard`), не папки, отданные через SAF.
- Иконка legacy PNG, без adaptive-icon.
- Play не примет `MANAGE_EXTERNAL_STORAGE` без обоснования — это сборка для себя (sideload).
