import base64
import importlib.util
import pathlib
import unittest

path = pathlib.Path(__file__).parents[1] / "render_secrets.py"
spec = importlib.util.spec_from_file_location("render_secrets", path)
render_secrets = importlib.util.module_from_spec(spec)
spec.loader.exec_module(render_secrets)


def valid_secrets(**changes):
    key = base64.b64encode(b"k" * 32).decode()
    secrets = {name: "value" for name in render_secrets.REQUIRED}
    secrets.update({name: key for name in render_secrets.AES_KEYS})
    secrets.update(changes)
    return secrets


class RenderSecretsTest(unittest.TestCase):
    def test_accepts_required_values_without_optional_ones(self):
        self.assertEqual([], render_secrets.find_problems(valid_secrets()))

    def test_reports_each_missing_required_value(self):
        problems = render_secrets.find_problems({})
        self.assertEqual(len(render_secrets.REQUIRED), len(problems))

    def test_reports_mistyped_name(self):
        self.assertIn("GMS_KEY", render_secrets.find_problems(valid_secrets(GMS_KEY="value"))[0])

    def test_rejects_values_spring_would_read_differently(self):
        for value in ("secret\n", " secret", "비밀", "a${b}c"):
            with self.subTest(value=value):
                self.assertEqual(1, len(render_secrets.find_problems(valid_secrets(DB_PASSWORD=value))))

    def test_rejects_encryption_key_that_is_not_32_bytes(self):
        short = base64.b64encode(b"short").decode()
        for value in (short, "not base64!"):
            with self.subTest(value=value):
                problems = render_secrets.find_problems(valid_secrets(TRADE101_MEMBER_ENCRYPTION_KEY=value))
                self.assertEqual(1, len(problems))

    def test_never_includes_values_in_problems(self):
        problems = render_secrets.find_problems(valid_secrets(DB_PASSWORD=" hunter2 ", TYPO="hunter2"))
        self.assertNotIn("hunter2", "".join(problems))

    def test_escapes_backslash_for_properties_format(self):
        self.assertEqual("DB_PASSWORD=a\\\\b=c#d\n", render_secrets.to_properties({"DB_PASSWORD": "a\\b=c#d"}))


if __name__ == "__main__":
    unittest.main()
