Needs you (outside the repo):
1. The PGP secrets stay as they are.
2. micrometer dependency: investigate the `PersistenceSuite` failure with `mongodb-driver` 3.3.6 and `micrometer-mongodb` 1.0.3 (`micrometer-mongodb` 1.0.3 was compiled against a different `mongodb-driver` API than 3.3.6.)