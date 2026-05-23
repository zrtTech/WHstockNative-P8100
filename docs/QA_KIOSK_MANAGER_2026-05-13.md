# QA: режим киоска и менеджера

Дата проверки: 2026-05-13  
Устройство: Android Emulator `emulator-5554`, Pixel Tablet, экран 2560x1600  
APK: `app/build/outputs/apk/debug/app-debug.apk`  
Пакет: `ru.whstock.app`

## Краткий итог

Проверен основной поток: киоск -> поиск товара -> выбор характеристики -> карточка товара -> временный режим менеджера -> редактирование полей товара -> добавление и изменение складских строк -> перемещение метража.

Статус после исправления и clean-сборки: основной сценарий проходит, автоматические тесты проходят, crash buffer после финального прогона пустой.

Обновление после исправления ошибок: диалог входа менеджера/сотрудника переведён на `DialogLoginBinding`, чтобы обязательные элементы `dialog_login` проверялись на этапе сборки, а не через runtime `findViewById`. Также убраны локальные Kotlin compiler warnings в безопасных местах.

Обновление дизайна: ресурсы приложения приведены к `Cream Modern` из `C:\Users\zarte\Downloads\design_spec.html`: токены цветов синхронизированы, ночная тема переведена на graphite/cream spec, старые `Widget.MaterialComponents.*`, emoji-иконки, hardcoded hex в layout/drawable, ненулевые `letterSpacing` и лишний elevation убраны. Для ключевых экранов добавлены `layout-sw600dp` варианты.

## Автоматические проверки

- `./gradlew.bat clean assembleDebug --console=plain` - успешно.
- `./gradlew.bat testDebugUnitTest --console=plain` - успешно.
- `./gradlew.bat connectedDebugAndroidTest --console=plain` - успешно, 7 тестов на Pixel Tablet.
- `./gradlew.bat clean assembleDebug testDebugUnitTest connectedDebugAndroidTest --console=plain` - успешно после финальных исправлений, 7 instrumented tests на Pixel Tablet.
- `./gradlew.bat clean assembleDebug testDebugUnitTest --console=plain` - успешно после дизайн-правок.
- `./gradlew.bat connectedDebugAndroidTest --console=plain` - успешно после дизайн-правок, 7 тестов на Pixel Tablet.
- Static audit после дизайн-правок:
  - `rg '#[0-9A-Fa-f]{6,8}|Widget\.MaterialComponents|📷|🔎|←|→|▼|@android:color/white|android:elevation="[1-9]|app:cardElevation="[1-9]' ...layout ...drawable` - совпадений нет.
  - `rg --pcre2 'android:letterSpacing="(?!0\.0")' ...layout ...values` - совпадений нет.
- `adb logcat -d -b crash` после финального ручного прогона - пустой crash buffer.

Замечания сборки: Gradle печатает предупреждения о deprecated Android Gradle Plugin options и Kotlin deprecation warnings, сборку не блокируют.

## Журнал ручных действий

1. Установлен debug APK на эмулятор:
   - `adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk`
   - результат: `Success`.

2. Очищены данные приложения для воспроизводимого первого запуска:
   - `adb -s emulator-5554 shell pm clear ru.whstock.app`
   - результат: `Success`.

3. Запущено приложение:
   - `adb -s emulator-5554 shell am start -n ru.whstock.app/.MainActivity`
   - результат: открылся экран киоска.

4. Проверен стартовый экран киоска:
   - есть ручной ввод `Артикул или штрихкод`;
   - есть кнопки `Из буфера`, `Найти товар`, `Войти как менеджер`;
   - справа виден блок A4 `Печать листа A4`, `Собрать лист этикеток`, `Открыть A4`.
   - скриншот: `kiosk-start.png`.

5. В киоске введён артикул `LP001` и нажата кнопка `Найти товар`.
   - результат: найден демо-товар, открыт диалог выбора характеристики.
   - варианты: `Натуральный / 150см`, `Тёмный / 150см`.
   - скриншот: `after-search-lp001.png`.

6. Выбрана характеристика `Натуральный / 150см`.
   - результат: открыта карточка товара.
   - в клиентском режиме видны название, цена, характеристики, остатки;
   - менеджерские действия скрыты;
   - автозакрытие возвращает в киоск, кнопка `Не закрывать` отключает таймер.
   - скриншоты: `product-card-customer.png`, `product-card-keep-open.png`.

7. Нажата кнопка `МЕНЕДЖЕР` на карточке.
   - первичный результат: обнаружен crash, см. раздел "Найденные дефекты".
   - после исправления и clean-сборки: диалог входа открылся корректно.
   - введён PIN `1234`, нажато `Войти`.
   - скриншот: `manager-login-clean.png`.

8. Проверено состояние карточки в менеджерском режиме:
   - появились `Найти`, `Завершить правку`, `Хангер`, `Добавить склад`, `Массовая правка полей`;
   - появились стоимость остатков и финансовая сводка;
   - кнопка синхронизации сначала показала `Изменений нет` и была disabled.
   - скриншот: `product-card-manager-mode.png`.

9. Проверена inline-правка поля `Бренд`.
   - открыт диалог `Бренд`;
   - введено `TESTBRAND`;
   - результат: значение на карточке стало `TESTBRAND`, появился индикатор `несохранено`, кнопка `Отправить в 1С` стала активной.
   - скриншоты: `inline-brand-dialog.png`, `after-brand-edit.png`.

10. Проверено добавление складской строки.
    - нажато `+ Добавить склад`;
    - склад по умолчанию: `Магазин`;
    - введена ячейка `D5`;
    - введён метраж `3.4`;
    - результат: появилась строка `Магазин / D5 / 3.40 м`;
    - итоги изменились с `10.70 м` до `14.10 м`, локации с 3 до 4, стоимость пересчиталась.
    - скриншот: `after-add-stock-row.png`.

11. Проверено уменьшение существующего остатка и перемещение.
    - открыта строка `склад / C-14 / 7.00 м`;
    - метраж изменён на `6.0`;
    - результат: открылся обязательный диалог `Куда делся метраж?`;
    - выбран вариант `Перемещено на другой склад / в другую ячейку`;
    - склад назначения: `Магазин`;
    - ячейка назначения: `E7`;
    - результат: исходная строка стала `склад / C-14 / 6.00 м`, добавилась строка `Магазин / E7 / 1.00 м`;
    - общий метраж остался `14.10 м`, число локаций стало 5.
    - скриншот: `after-stock-move.png`.

12. Проверена кнопка `Отправить в 1С` без настроенного сервера.
    - результат: приложение не упало, карточка осталась открытой с состоянием `несохранено`;
    - crash buffer после проверки пустой.

13. Проверена `Массовая правка полей`.
    - результат: открылся диалог с 8 полями: артикул, наименование, полное наименование, цена, ширина, состав, бренд, плотность.

14. Проверен менеджерский поиск.
    - результат: открылся диалог `Найти товар` с полем `Артикул или штрихкод` и кнопками `Отмена`/`Найти`.
    - скриншот: `manager-search-dialog.png`.

15. После приведения к `design_spec.html` выполнен дизайн smoke на Pixel Tablet.
    - установлен свежий debug APK через `installDebug`;
    - открыт kiosk: подтверждены cream/indigo layout, A4-панель, ручной ввод, CTA и manager entry;
    - выполнен поиск `LP001`: открылся диалог выбора характеристики в Cream Modern стиле;
    - открыт login dialog менеджера: header, icon, TextInput и кнопки отображаются без crash;
    - crash buffer после проверки пустой.
    - скриншоты: `design-kiosk-smoke.png`, `design-product-smoke.png`, `design-login-smoke.png`.

## Найденные дефекты и исправления

### P0: crash при входе в менеджерский режим с карточки товара

Симптом: после нажатия `МЕНЕДЖЕР` приложение уходило на домашний экран Android.

Crash:

```text
java.lang.NullPointerException
Attempt to invoke virtual method 'void android.widget.TextView.setText(...)' on a null object reference
at ru.whstock.app.MainActivity.showLoginDialog(MainActivity.kt:642)
```

После первой защиты обнаружился второй crash:

```text
java.lang.NullPointerException
Attempt to invoke virtual method 'void MaterialButton.setOnClickListener(...)' on a null object reference
at ru.whstock.app.MainActivity.showLoginDialog(MainActivity.kt:701)
```

Причина: в incremental build попал stale `layout-sw600dp/dialog_login.xml`, которого нет в исходниках, но который оставался в intermediates после предыдущих изменений ресурсов. Он не содержал ожидаемые элементы диалога.

Что сделано:

- В `MainActivity.kt` диалог входа переведён с ручного `findViewById` на `DialogLoginBinding`, чтобы все обязательные view-id (`login_subtitle`, `login_cancel_button`, `login_confirm_button`, `password_input`) были проверяемыми через binding.
- Выполнена `clean assembleDebug`, после чего stale `layout-sw600dp/dialog_login` исчез из `app/build/intermediates`, и диалог входа стал содержать актуальные `login_subtitle`, `login_cancel_button`, `login_confirm_button`.

Статус: после clean-сборки вход в менеджерский режим проходит.

### Compiler warnings в коде приложения

Убраны безопасные предупреждения:

- `Locale("ru")` заменён на `Locale.forLanguageTag("ru")`.
- `Locale("ru", "RU")` в unit-тесте заменён на `Locale.forLanguageTag("ru-RU")`.
- `flatMapLatest` в `DocumentListViewModel` помечен `@OptIn(ExperimentalCoroutinesApi::class)`.
- Убрана всегда ложная nullable-проверка `photoToggleRow == null`.
- Deprecated `statusBarColor` локально подавлен через `@Suppress("DEPRECATION")`, потому что текущий код всё ещё поддерживает существующую схему окраски status bar.

## Ограничения проверки

- Проверка выполнялась на демо-данных, потому что `serverUrl` пустой, а `ProductRepository` в этом режиме возвращает demo product.
- Реальная отправка в 1С и реальная печать не подтверждались внешним сервером/принтером; проверена UI-обработка и отсутствие crash.
- Полный ручной прогон всех типов документов через UI не выполнялся в этом проходе; документная часть покрыта `connectedDebugAndroidTest` DAO/migration тестами и unit-тестами синхронизации.

## Артефакты

Скриншоты сохранены в корне рабочей папки:

- `kiosk-start.png`
- `after-search-lp001.png`
- `product-card-customer.png`
- `product-card-keep-open.png`
- `manager-login-clean.png`
- `product-card-manager-mode.png`
- `inline-brand-dialog.png`
- `after-brand-edit.png`
- `after-add-stock-row.png`
- `after-stock-move.png`
- `manager-search-dialog.png`
- `design-kiosk-smoke.png`
- `design-product-smoke.png`
- `design-login-smoke.png`
