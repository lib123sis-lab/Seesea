import hashlib, unittest
from audit_descriptor import validate_descriptor

def document(files):
 return {'files':files,'symlinks':{},'sha256':hashlib.sha256(', '.join(k+v for k,v in sorted(files.items())).encode('utf-8')).hexdigest()}
class DescriptorAuditTests(unittest.TestCase):
 def test_valid_unicode_and_parents(self):
  self.assertEqual(validate_descriptor(document({'词库':'','词库/a.txt':'a'*64})),1)
 def test_windows_directory_separator_is_rejected(self):
  with self.assertRaises(ValueError):validate_descriptor(document({'usr\\share':'','usr/share/a':'a'*64}))
 def test_missing_or_file_parent_is_rejected(self):
  for files in [{'usr/share/a':'a'*64},{'usr':'a'*64,'usr/a':'a'*64}]:
   with self.assertRaises(ValueError):validate_descriptor(document(files))
 def test_traversal_and_absolute_names_are_rejected(self):
  for key in ['/absolute','../escape','a/./b','a//b','C:/outside']:
   with self.assertRaises(ValueError):validate_descriptor(document({key:'a'*64}))
 def test_hash_and_digest_validation(self):
  with self.assertRaises(ValueError):validate_descriptor(document({'a':'invalid'}))
  doc=document({'a':'a'*64});doc['sha256']='0'*64
  with self.assertRaises(ValueError):validate_descriptor(doc)
 def test_symlink_collision_is_rejected(self):
  doc=document({'a':'a'*64});doc['symlinks']={'a':'other'}
  with self.assertRaises(ValueError):validate_descriptor(doc)
if __name__=='__main__':unittest.main()
