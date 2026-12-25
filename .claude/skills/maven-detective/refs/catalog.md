[diagnosis flow]
collect error lines (events JSONL, or text log via MavenLogParser) → each rule tests patterns (named groups ⇒ variables) → checks from `checks` run in order → first confirming check with own cause replaces cause + supplies first quick fix; else rule text applies
several rules match ⇒ higher priority first
patterns see single lines; exception: BuildFailure.searchableLines adds `There was an error in the forked process: <reason>` (Surefire puts the reason on the next line)
[INFO] [ERROR] x (Maven started by Maven) ⇒ inner level counts (LogPrefix)
upload messages differ per transport: Maven ≤3.5 `Return code is: 400`, 3.6.1 `with status code 400`, 3.6.3 `Transfer failed for URL 400`, 3.8 `status: 400`, 3.9 `status code: 400`, 4 `HTTP Status: 400`, okhttp `Error code 400` ⇒ new status pattern takes all forms

[build-doctor-v1.yaml]
core/src/main/resources/io/github/bitshiftdev/mavendetective/core/catalog/build-doctor-v1.yaml; fields documented in file header
regex always 'single quotes' (apostrophe = ''); MiniYaml: no anchors, tags, flow mappings, multiple documents
cause placeholders: {var}, {var|fallback}, {a,b|fallback}
base text German; directly below every category/cause/label (also in pattern mappings + fix) add `…_en:` (TextsTest.katalogHatJedenTextAufEnglisch; Rule.getX picks via Texts.pick, _de would work too)
javac messages follow locale of Maven's JVM ⇒ compiler patterns + extract cover English, German, Japanese, Chinese, e.g. `(?:package |Package |パッケージ|程序包)…(?: does not exist| ist nicht vorhanden|は存在しません|不存在)`; new compiler pattern ⇒ all 4 forms
rule 18 compile-error = every javac/Kotlin message not excluded by its negative lookahead ⇒ new compiler pattern in rule 9 ⇒ exclude it there too (all 4 forms)
word end after Latin before CJK: (?!\w), NEVER \b (Java 8: no \b between "servlet" and "は")
Japanese forms with class before verb (`…のクラス・ファイルが見つかりません`, `…にアクセスできません`) = own pattern entry

[new rule]
1 add rule to yaml
2 ≥3 test logs core/src/test/resources/logs/<rule-id>__<description>.log; variants: Maven 3.9 / Maven 4 or second message form / CI prefix or Windows / other javac locale
  LogCatalogTest: every file diagnosed as rule in its name; every rule ≥ MIN_LOGS_PER_RULE = 3 logs
  Windows log with CRLF: `crlf` in file name (.gitattributes exempts it from LF normalisation)
  raw material: fixture runs keep logs in build/fixture-logs/<maven-version>/; real logs of other projects: github.com/chains-project/bump (measuring: docs/catalog-measurement.md, draw logs with tools/measurement/collect.py; NEVER tune on the set you report)
3 near misses: logs-negative/<rule-id>__<description>.log ⇒ rule in no diagnosis (warnings instead of errors, 403/ZipException/ClassNotFoundException from tests)
4 two errors: logs-multi/<higher-rule>+<lower-rule>__<description>.log ⇒ higher priority first, other follows; name ordered by priority
5 reproducible ⇒ fixture (refs/extension-ci.md)
6 README table/sections for new categories/checks
