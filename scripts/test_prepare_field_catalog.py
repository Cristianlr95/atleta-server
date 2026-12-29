import importlib.util
import io
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location(
    'prepare_field_catalog', Path(__file__).with_name('prepare-field-catalog.py'))
catalog = importlib.util.module_from_spec(spec)
spec.loader.exec_module(catalog)


class CatalogImportTest(unittest.TestCase):
    def test_preflight_and_rollback(self):
        source = io.StringIO(','.join(catalog.HEADER) + '\n'
            'way,1,Cancha Ñandú,,Concepción,-36.8,-73.05,yes,2026-01-01\n'
            'node,2,,,Concepción,-36.7,-73.05,,2026-01-01\n'
            'way,3,Cancha Sur,,,-36.7,-73.05,public,2026-01-01\n'
            'way,4,Privada,,Concepción,-36.7,-73.05,private,2026-01-01\n'
            'way,5,Nada,,Concepción,999,-73.05,,2026-01-01\n'
            'way,6,"Cancha, \\test",,Concepción,-36.7,-73.05,customers,2026-01-01\n')
        output = io.StringIO()
        counts = catalog.prepare(source, output)
        self.assertEqual(counts['source_rows'], 6)
        self.assertEqual(counts['staged_rows'], 5)
        self.assertEqual(counts['ELIGIBLE'], 2)
        self.assertEqual(counts['NAME_MISSING'], 1)
        self.assertEqual(counts['COMMUNE_MISSING'], 1)
        self.assertEqual(counts['RESTRICTED_OR_UNSUPPORTED_ACCESS'], 1)
        self.assertEqual(counts['invalid-coordinates'], 1)
        self.assertTrue(output.getvalue().endswith('ROLLBACK; -- ensayo, no persiste cambios\n'))
        self.assertIn('creator_uuid', output.getvalue())
        self.assertIn('ON CONFLICT DO NOTHING', output.getvalue())

    def test_commit_requires_explicit_flag(self):
        output = io.StringIO()
        catalog.prepare(io.StringIO(','.join(catalog.HEADER) + '\n'), output, True)
        self.assertTrue(output.getvalue().endswith('COMMIT;\n'))

    def test_wrong_schema_rejected(self):
        with self.assertRaises(ValueError):
            catalog.prepare(io.StringIO('x,y,z\n'), io.StringIO())


if __name__ == '__main__':
    unittest.main()
