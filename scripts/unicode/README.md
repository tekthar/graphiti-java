# Unicode 15 tables

graphiti-java must give the same results as upstream Python Graphiti, which reads Unicode 15.0 character data. Each
JDK carries its own Unicode version (10.0 in JDK 11, 13.0 in JDK 17, 15.0 in JDK 21), so tokenising, lowercasing,
Python-style `repr` and word matching go through `com.tekthar.graphiti.utils.Unicode15`, which overrides the JDK's data
for every code point that changed between Unicode 10.0 and 15.0. Without it, JDK 11 would not lowercase Georgian
Mtavruli, would treat letters from newer scripts as punctuation, and would escape them in prompt text.

`Unicode15.java` is generated. To regenerate it, for example when the upstream baseline moves to a Python with a newer
Unicode version (use a JDK with that version's data in place of JDK 21):

```bash
javac --release 11 -d /tmp/unicode scripts/unicode/Dump.java
/usr/lib/jvm/java-11-openjdk-amd64/bin/java -cp /tmp/unicode Dump /tmp/unicode/jdk11.tsv
/usr/lib/jvm/java-21-openjdk-amd64/bin/java -cp /tmp/unicode Dump /tmp/unicode/jdk21.tsv
python3 scripts/unicode/gen.py /tmp/unicode/jdk11.tsv /tmp/unicode/jdk21.tsv \
  scripts/unicode/Unicode15.template.java graphiti-core/src/main/java/com/tekthar/graphiti/utils/Unicode15.java
```

`gen.py` asserts what the class relies on: changed case mappings are one code point to one, and letters, numbers and
cased characters are only ever added, never removed. `Unicode15Test` checks the result against the JDK for every code
point when it runs on JDK 21, and checks known cases on every JDK.
