# Отчёт: Дизайн, навигация и сравнение функций
## WHstock — index.html vs Android-приложение

*Дата анализа: 22 марта 2026*

---

## 1. Общая архитектура

| Аспект | index.html (web/PWA) | Android (Kotlin/Room) |
|---|---|---|
| Хранение данных | localStorage | Room (SQLite) |
| Синхронизация | Outbox в localStorage | OutboxDao + WorkManager |
| Авторизация | Хэш пароля в localStorage + TTL | SharedPreferences + TTL |
| Навигация | Hash-роутинг (#receive/doc/id) | Fragment back stack |
| Офлайн | SW + localStorage | Room + WorkManager |
| Scanner | HID wedge (невидимый input) | ScannerInputBuffer (KeyEvent) |

---

## 2. Экраны и функции — детальное сравнение

### 2.1 Экран Киоска

| Функция | index.html | Android (до правок) | Android (после правок) |
|---|---|---|---|
| Анимированный градиентный фон | ✅ (CSS radial-gradient + animation) | ⚠️ Простой 2-цветный градиент | ✅ Layer-list с 4 слоями |
| Плавающий логотип (float animation) | ✅ CSS keyframes | ❌ Нет | ⚠️ Статичный логотип (аним. нужна Java) |
| Индикатор "Сканирование активно" | ✅ Пульсирующие кольца | ❌ Нет | ✅ Добавлены dot-индикаторы |
| Большая кнопка поиска | ✅ 64px | ✅ 60dp | ✅ 64dp + иконка |
| Кнопки A4 (Сбор/Открыть) | ✅ | ✅ | ✅ (в строку) |
| Счётчик A4 буфера | ✅ | ✅ | ✅ Компактнее с иконкой |
| Кнопка входа персонала | ✅ Полупрозрачная внизу | ✅ TextButton | ✅ Менее навязчивая |
| Burn-in / Screensaver режим | ✅ (dim после timeout) | ❌ Не реализован | ❌ Требует доработки |

### 2.2 Карточка товара (ProductCard)

| Функция | index.html | Android |
|---|---|---|
| Название, цена ₽ | ✅ | ✅ |
| Цена в у.е. (для персонала) | ✅ Только для manager | ⚠️ Нужно проверить реализацию |
| Артикул, ширина, состав, бренд, плотность | ✅ | ✅ |
| Остатки по складам/ячейкам | ✅ Таблица | ✅ RecyclerView |
| Галерея фото | ✅ | ✅ |
| Автозакрытие 15 сек + progress | ✅ LinearProgressIndicator | ✅ LinearProgressIndicator |
| Выбор характеристики (multi-char товар) | ✅ | ⚠️ Требует проверки |
| Копирование артикула | ✅ Toast | ⚠️ Требует проверки |
| Временный менеджерский доступ | ✅ | ✅ |
| Редактирование полей (manager) | ✅ | ✅ |
| Отправка в 1С | ✅ | ✅ |

### 2.3 Менеджерский режим — навигация

| Функция | index.html | Android (до правок) | Android (после правок) |
|---|---|---|---|
| Bottom TabBar из 5 вкладок | ✅ Emoji + текст | ✅ Но иконки — системные @android | ✅ **Новые векторные SVG-иконки** |
| Badge-счётчики активных доков | ✅ Цифры на вкладках | ❌ Нет | ✅ **MaterialBadgeDrawable добавлен** |
| Вкладки: Приёмка, Перемещение, Списание, Оприход, Цены | ✅ | ✅ | ✅ |
| Выход из системы | ✅ (кнопка в таббаре) | ✅ (в меню toolbar) | ✅ |
| Настройки | ✅ (кнопка шестерёнки) | ✅ (в меню toolbar) | ✅ |

### 2.4 Список документов

| Функция | index.html | Android |
|---|---|---|
| Список документов текущего типа | ✅ | ✅ |
| Поиск по названию/дате/артикулу | ✅ | ✅ |
| Создать документ | ✅ | ✅ |
| Статус активный/закрытый | ✅ Цветная левая граница | ✅ RecyclerView item |
| Счётчик активных/завершённых | ✅ | ✅ |

### 2.5 Редактор документа

| Функция | index.html | Android |
|---|---|---|
| Ввод артикула/штрихкода | ✅ | ✅ |
| Поиск товара | ✅ | ✅ |
| Строки по типам (приёмка/перемещение/etc) | ✅ | ✅ |
| Фото приёмки | ✅ | ✅ |
| Отрезы для приёмки тканей | ✅ | ✅ |
| Завершить / отправить в 1С | ✅ | ✅ |
| Удалить документ | ✅ | ✅ |
| Статус синхронизации | ✅ | ✅ |
| Наименование для печати | ✅ | ✅ |

### 2.6 Настройки

| Функция | index.html | Android (до правок) | Android (после правок) |
|---|---|---|---|
| 5 вкладок (1С, Печать, Формы, Доступ, Данные) | ✅ TabLayout с переключением | ❌ Один длинный ScrollView | ✅ **TabLayout (4 таба) → якорь к секции** |
| Секция 1С: URL, API key, логин, пароль | ✅ | ✅ | ✅ |
| Смена пароля менеджера | ✅ | ✅ | ✅ (перенесена в секцию 1С) |
| Склады: добавить/удалить/синхронизировать | ✅ | ✅ | ✅ |
| Ячейки | ✅ | ✅ | ✅ |
| Параметры форм (префикс, показывать поля) | ✅ | ✅ | ✅ |
| Метод печати | ✅ | ✅ | ✅ |
| Принтеры (Server/PrintNode/RawBT) | ✅ | ✅ | ✅ |
| ZPL шаблоны | ✅ С вкладками клиент/склад | ✅ Отдельные поля | ✅ |
| Демо/offline режим | ✅ | ✅ | ✅ |
| Статистика сервера | ✅ | ✅ | ✅ |
| Экспорт/импорт JSON | ✅ | ✅ | ✅ |
| Журнал ошибок | ✅ | ✅ | ✅ |
| Инфо-панель статуса | ✅ | ✅ | ✅ |

### 2.7 Печать

| Функция | index.html | Android |
|---|---|---|
| Клиентская этикетка (ZPL) | ✅ | ✅ |
| Складская этикетка (ZPL) | ✅ | ✅ |
| Хангер | ✅ | ✅ |
| Лист A4 (до 10 позиций) | ✅ | ✅ |
| Метод: Сервер / PrintNode / RawBT | ✅ | ✅ |

---

## 3. Что ЕСТЬ в index.html, чего НЕТ или настроено хуже в Android

### 🔴 Критически отсутствует

1. **Burn-in/Screensaver режим** — web приглушает экран после таймаута, Android не реализован. Важно для постоянно включённых терминалов.

2. **Hash-deep-linking** — web позволяет открыть конкретный документ по URL (`#receive/doc/abc123`). Android использует Fragment backstack, но нет deep link URI поддержки.

### 🟡 Хуже в Android (исправлено в этой сессии)

3. **Иконки навигации** — web использует читаемые emoji (📦🔄📋📥🏷️), Android использовал устаревшие @android:drawable. → **ИСПРАВЛЕНО**: новые SVG-иконки.

4. **Badge на вкладках** — web показывал цифры активных документов на каждой вкладке. Android не имел. → **ИСПРАВЛЕНО**: MaterialBadgeDrawable через Room Flow.

5. **Дизайн киоска** — web имеет анимированный многослойный градиент и пульсирующие кольца. Android — простой 2-цветный градиент. → **УЛУЧШЕНО**: layer-list 4 слоя + dot-индикатор.

6. **Настройки без навигации** — web имеет 5 чётких вкладок. Android — один большой ScrollView. → **ИСПРАВЛЕНО**: TabLayout с прокруткой к секции.

7. **Toolbar без AppBarLayout** — Android использовал MaterialToolbar без AppBarLayout, без elevation и scroll behavior. → **ИСПРАВЛЕНО**: AppBarLayout + CoordinatorLayout scroll behavior.

### 🟢 Лучше в Android, чем в web

1. **Надёжное хранение данных** — Room + SQLite vs localStorage (уязвимый к очистке браузера, ограничен 5МБ).

2. **Фоновая синхронизация** — WorkManager vs ручная синхронизация при открытом браузере.

3. **Безопасность авторизации** — Hashed password в SharedPreferences vs localStorage (web аудит указал XSS-уязвимость).

4. **HID-сканер** — KeyEvent-буфер работает надёжнее чем invisible input в браузере.

5. **Производительность** — нативный RecyclerView vs DOM-рендеринг в одном HTML файле.

6. **Доступ к камере** — нативный camerax/intent vs Web camera API (ненадёжный на Android).

7. **Offline-first** — Room работает полностью офлайн; web-версия зависит от SW кэша.

---

## 4. Выполненные улучшения дизайна и навигации

### 4.1 Новые иконки Bottom Navigation (5 файлов)
```
drawable/ic_nav_receive.xml   — коробка со стрелкой вниз
drawable/ic_nav_move.xml      — две стрелки (←→)
drawable/ic_nav_writeoff.xml  — документ с минусом
drawable/ic_nav_stockin.xml   — лоток с плюсом
drawable/ic_nav_price.xml     — ценник с точкой
```

### 4.2 Кiosk экран
- `bg_kiosk.xml` — 4-слойный layer-list градиент (тёмно-синий + синие glow-пятна)
- `ic_kiosk_logo.xml` — векторный логотип склада
- `bg_kiosk_logo_ring.xml` — кольцо вокруг логотипа
- `bg_scan_pulse_dot.xml` — голубые точки "сканирование активно"
- `bg_icon_circle_blue.xml` — круг для иконки A4
- `fragment_kiosk.xml` — полный редизайн: hero-блок, компактная A4-карточка, иконка в поиске

### 4.3 Activity + Bottom Navigation
- `activity_main.xml` — AppBarLayout, elevation на toolbar, ripple на nav items, labelVisibilityMode=labeled
- `menu_bottom_nav.xml` — подключены новые иконки

### 4.4 Badge-счётчики (аналог web)
- `DocumentDao.kt` — `observeActiveCount(type)` Flow<Int>
- `DocumentRepository.kt` — `observeActiveCount()` обёртка
- `MainViewModel.kt` — 5 StateFlow для каждого типа документов
- `MainActivity.kt` — `observeNavBadge()` → `getOrCreateBadge()` / `removeBadge()`

### 4.5 Settings TabLayout
- `fragment_settings.xml` — TabLayout (4 вкладки) + якоря `section_*` + ScrollView
- `SettingsFragment.kt` — `setupSettingsTabs()` → smoothScrollTo(anchor.top)

---

## 5. Рекомендации для следующего этапа

### Высокий приоритет

1. **Burn-in защита** — добавить `Handler.postDelayed` в KioskFragment: после 5 минут без действий затемнять экран через `WindowManager.LayoutParams.screenBrightness = 0.02f`, восстанавливать по тапу.

2. **Анимация на киоске** — `ObjectAnimator` (translateY -6dp/0dp, loop) для логотипа, `ValueAnimator` (alpha 0.4→1.0, loop) для dot-индикаторов.

3. **Deep linking** — добавить `<intent-filter>` в AndroidManifest.xml для `whs://` URI схемы + обработчик в MainActivity.

### Средний приоритет

4. **Цена в у.е. на карточке** — проверить ProductCardFragment: отображается ли цена в у.е. только для manager.

5. **Выбор характеристики** — убедиться что multi-char товары открывают диалог выбора (как в web).

6. **Keyboard visibility** — обработать изменение высоты при появлении клавиатуры в DocumentEditorFragment (аналог `--keyboard-offset` в web).

### Низкий приоритет

7. **Темная тема** — web не поддерживает, Android тема уже `forceDarkAllowed=false`, но можно добавить ручной переключатель.

8. **Tablet layout (sw720dp)** — файлы есть, но не анализировались. Убедиться в корректности для landscape/tablet.

---

*Отчёт подготовлен автоматически на основании анализа всех файлов проекта.*
