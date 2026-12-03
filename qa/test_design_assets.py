"""Bundled typography/icons remain offline and redistributable."""
from pathlib import Path
import unittest

ASSETS = Path(__file__).resolve().parent.parent / "app/src/main/assets/fonts"


class DesignAssetsTest(unittest.TestCase):
    def test_fonts_and_licenses_are_packaged(self):
        for font, license_name, notice in (
            ("InterVariable.ttf", "LICENSE-Inter.txt", "SIL OPEN FONT LICENSE"),
            ("MaterialIconsRound-Regular.otf", "LICENSE-Material-Icons.txt", "Apache License"),
        ):
            with self.subTest(font=font):
                self.assertGreater((ASSETS / font).stat().st_size, 100_000)
                self.assertIn(notice, (ASSETS / license_name).read_text())


if __name__ == "__main__":
    unittest.main()
