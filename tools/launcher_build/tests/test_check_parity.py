import unittest

from tools.launcher_build import check_parity as cp

INV = """# ЧАСТЬ A. Экран
### 0. Арх
### 1. Визуал
# ЧАСТЬ B. Мастер
### 0. Карта
"""
SPEC = """## Убранные функции

| Функция сейчас | Что вместо | Причина |
|---|---|---|
| Сфера | Кольцо | Визуал |
| Виджеты | Разделы | Дизайн |

## Перенос логики
"""


def parity(removed=("Сфера", "Виджеты"), status="перенесена", sources="A0 B0", service="A1"):
    rem = "\n".join(f"| {n} | A0 | убрана | x |" for n in removed)
    return f"""## Функции

| Функция | Источник | Статус | Где |
|---|---|---|---|
| Часы | {sources} | {status} | главный |

## Служебные разделы инвентаря (не функции)

Служебные: {service}.

## Убранные функции

| Функция сейчас | Источник | Статус | Что вместо |
|---|---|---|---|
{rem}

## UDP-команды (порт 8086)

| Команда | Статус | Где |
|---|---|---|
| style_sync | убрана | x |
| eq, dsp | сохранена | x |

## Ключи конфигурации (предварительно)

| Ключ | Статус | Где |
|---|---|---|
| `audio.micMuted` | перенесена | x |
| `mqtt.*` | перенесена | x |
"""


class ParityTest(unittest.TestCase):
    def run_check(self, p, contract=None, req=False):
        return cp.check(p, INV, SPEC, contract, req)

    def test_ok_without_contract_warns(self):
        problems, warnings = self.run_check(parity())
        self.assertEqual(problems, [])
        self.assertEqual(len(warnings), 1)

    def test_require_contract_fails(self):
        problems, _ = self.run_check(parity(), req=True)
        self.assertEqual(len(problems), 1)

    def test_bad_status(self):
        problems, _ = self.run_check(parity(status="возможно"))
        self.assertTrue(any("статус" in p for p in problems))

    def test_uncovered_inventory_section(self):
        problems, _ = self.run_check(parity(sources="A0", service="A1"))
        self.assertEqual(problems, ["раздел инвентаря B0 не упомянут в parity.md"])

    def test_removed_missing_and_extra(self):
        problems, _ = self.run_check(parity(removed=("Сфера", "Лишнее")))
        self.assertEqual(len(problems), 2)
        self.assertTrue(any("Виджеты" in p for p in problems))
        self.assertTrue(any("Лишнее" in p for p in problems))

    def test_contract_all_known(self):
        contract = "## UDP\n- `style_sync`, `eq`\n## Ключи config\n- `audio.micMuted`, `mqtt.broker`\n"
        problems, warnings = self.run_check(parity(), contract)
        self.assertEqual((problems, warnings), ([], []))

    def test_contract_unknown_items(self):
        contract = "## UDP-команды\n- `new_cmd`\n## Ключи конфигурации\n- `audio.newKey`\n"
        problems, _ = self.run_check(parity(), contract)
        self.assertEqual(len(problems), 2)

    def test_inventory_and_spec_parsers(self):
        self.assertEqual(cp.inventory_sections(INV), {"A0", "A1", "B0"})
        self.assertEqual(cp.spec_removed_names(SPEC), ["Сфера", "Виджеты"])


if __name__ == "__main__":
    unittest.main()
