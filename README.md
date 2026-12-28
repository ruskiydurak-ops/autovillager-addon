# XetPy AutoVillager

Аддон для Meteor Client под Minecraft 1.20.4. Перенесён из модуля AutoVillager. Лицензия GPL-3.0.

## Как получить jar
1. Создайте репозиторий на github.com и загрузите в него всё из этой папки.
2. Убедитесь, что есть файл `.github/workflows/build.yml` (если не загрузился, создайте его через Add file > Create new file).
3. Вкладка Actions > Build > дождитесь зелёной галочки > внизу Artifacts > autovillager-addon.
4. Из скачанного архива положите jar без `-sources` в папку `mods` рядом с Meteor Client.

## Как пользоваться
1. Нужны безработный житель, лекторн и топор в хотбаре.
2. Задайте `add-x-pos`, `add-y-pos`, `add-z-pos`: где лекторн относительно вас.
3. В `enchant` впишите, например, `mending`, и включите модуль `auto-villager`.
4. Когда книга найдена, модуль выключится. Сторгуйтесь один раз, чтобы закрепить трейд.
