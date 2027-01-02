"""Layout contract only; device rendering remains an instrumentation check."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / 'app/src/main/java/org/fcitx/fcitx5/android/input'

class CandidateTypographyContract(unittest.TestCase):
    def test_handwriting_and_keyboard_candidates_apply_same_typography(self):
        keyboard = (SRC / 'candidates/CandidateItemUi.kt').read_text()
        handwriting = (SRC / 'handwriting/HandwritingWindow.kt').read_text()
        self.assertIn('CandidateTypography.apply(this)', keyboard)
        self.assertIn('CandidateTypography.apply(this)', handwriting)
        config = (SRC / 'candidates/CandidateTypography.kt').read_text()
        self.assertIn('TypedValue.COMPLEX_UNIT_SP', config)
        self.assertIn('Typeface.DEFAULT', config)
        self.assertIn('SIZE_SP = 20f', config)

class SymbolRoutingContract(unittest.TestCase):
    def test_geometry_symbol_routing_is_confined_to_chinese_canvas(self):
        source = (SRC / 'handwriting/offline/NeuralModel.java').read_text()
        self.assertIn('chinese && !SymbolEvidence.inspect(strokes).isEmpty()', source)

if __name__ == '__main__': unittest.main()
