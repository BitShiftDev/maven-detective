exit 3
### Versionskonflikte

3 Module – 1 riskant, 2 vom Projekt festgelegt, 2 harmlos

#### Modul `a` – 1 riskant, 2 vom Projekt festgelegt, 1 harmlos

| Befund | Artifact | Es gilt | Herkunft | Verlangt von |
|---|---|---|---|---|
| **riskant** | `org.util:util` | 2.0 | direkt angegeben, `a/pom.xml:24` | **3.0 (höher)**<br>• org.web:server:1.0 (compile)<br>**2.0**<br>• dem Modul selbst (compile)<br>• org.db:db:1.0 (compile) |
| vom Projekt festgelegt<br>⚠ Achtung: dependencyManagement legt 1.7 fest, weniger als die verlangte 2.0 – Code, der die neuere braucht, findet womöglich Klassen oder Methoden nicht | `org.log:log-api` | 1.7 | dependencyManagement, `pom.xml:17` | **2.0 (höher)**<br>• org.web:server:1.0 (compile) – dependencyManagement setzt 1.7 |
| vom Projekt festgelegt | `org.json:json` | 2.15 | BOM org.bom:bom:1.0, `repo/org/bom/bom/1.0/bom-1.0.pom:13` | **2.14**<br>• org.db:db:1.0 (compile) – dependencyManagement setzt 2.15 |
| harmlos | `org.io:io` | 1.1 | direkt angegeben, `a/pom.xml:29` | **1.1**<br>• dem Modul selbst (compile)<br>**1.0**<br>• org.db:db:1.0 (compile) |

#### Modul `b` – 0 riskant, 0 vom Projekt festgelegt, 1 harmlos

| Befund | Artifact | Es gilt | Herkunft | Verlangt von |
|---|---|---|---|---|
| harmlos | `org.io:io` | 1.1 | direkt angegeben, `b/pom.xml:19` | **1.1**<br>• dem Modul selbst (runtime)<br>**1.0**<br>• org.batch:batch:1.0 (compile) |
