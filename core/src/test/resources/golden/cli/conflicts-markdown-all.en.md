exit 3
### Version conflicts

3 modules – 1 risky, 2 set by the project, 2 harmless

#### Module `a` – 1 risky, 2 set by the project, 1 harmless

| Finding | Artifact | Applies | Origin | Requested by |
|---|---|---|---|---|
| **risky** | `org.util:util` | 2.0 | declared directly, `a/pom.xml:24` | **3.0 (higher)**<br>• org.web:server:1.0 (compile)<br>**2.0**<br>• the module itself (compile)<br>• org.db:db:1.0 (compile) |
| set by the project<br>⚠ Caution: dependencyManagement sets 1.7, below the requested 2.0 – code that needs the newer version may miss classes or methods | `org.log:log-api` | 1.7 | dependencyManagement, `pom.xml:17` | **2.0 (higher)**<br>• org.web:server:1.0 (compile) – dependencyManagement sets 1.7 |
| set by the project | `org.json:json` | 2.15 | BOM org.bom:bom:1.0, `repo/org/bom/bom/1.0/bom-1.0.pom:13` | **2.14**<br>• org.db:db:1.0 (compile) – dependencyManagement sets 2.15 |
| harmless | `org.io:io` | 1.1 | declared directly, `a/pom.xml:29` | **1.1**<br>• the module itself (compile)<br>**1.0**<br>• org.db:db:1.0 (compile) |

#### Module `b` – 0 risky, 0 set by the project, 1 harmless

| Finding | Artifact | Applies | Origin | Requested by |
|---|---|---|---|---|
| harmless | `org.io:io` | 1.1 | declared directly, `b/pom.xml:19` | **1.1**<br>• the module itself (runtime)<br>**1.0**<br>• org.batch:batch:1.0 (compile) |
