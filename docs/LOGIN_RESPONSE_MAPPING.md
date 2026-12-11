# Login response reflection mapping

The custom detailed login status reader uses three obfuscated static strings from
the injected client. Update its resource and regression test when the injected
client version changes; finding three existing string fields does not establish
that they are the response lines or that their order is correct.

## Verified version

For `net.runelite:injected-client:1.13.10`, the artifact SHA-256 is
`61a4e006b3f830073fd4a5830faa7f430cc1d8bba4ea4b40e9822cb105c22a94`.
The mapping is `by.cx`, `by.cu`, `by.cf`, in that order.

These are observations from the cached dependency's class files using Python ZIP
and constant-pool inspection plus JDK 17 `javap`. No game client was launched and
no account login was performed for this mapping investigation.

| Evidence | Meaning |
|---|---|
| `client.getLoginIndex():int` reads `by.cg` | `by` owns the active login screen state. |
| `qx.ai(String,String,String,int):void`, offsets 0–9 | `aload_0; putstatic by.cx`, then `aload_1; putstatic by.cu`, then `aload_2; putstatic by.cf`. This establishes response argument order. |
| `bx.az(int,int):void`, offsets 613–625 | Loads `kt.dz`, `kt.dn`, `kt.de` and calls `qx.ai`. This connects server login results to that writer. |
| `kt.<clinit>`, offsets 343, 2033, 984 | Initializes those strings to the three membership refusal lines below. |
| `by.dt(String,String,String):void`, offsets 0–9 | A second writer assigns the same arguments to the same fields in the same order. |

The membership response passed by `bx.az` is:

```text
You need a members' account to use this world.
Please subscribe to login to this world,
or use a different world.
```

```mermaid
flowchart LR
    A[Server login result] --> B[bx.az]
    B --> C[kt.dz / kt.dn / kt.de]
    C --> D[qx.ai]
    D --> E[by.cx / by.cu / by.cf]
    E --> F[LoginResponseReflectionReader]
```

## Reproducing the static check

Select the injected client JAR from the actual test runtime classpath or the
matching Gradle dependency cache. Use the JVM memory bounds when inspecting it:

```powershell
Get-FileHash -Algorithm SHA256 -LiteralPath $injectedClientJar
javap -J-Xms16m -J-Xmx128m -classpath $injectedClientJar -p -c qx
javap -J-Xms16m -J-Xmx128m -classpath $injectedClientJar -p -c bx
javap -J-Xms16m -J-Xmx128m -classpath $injectedClientJar -p -c kt
```

`LoginResponseReflectionReaderTest` checks the dependency version, resolves all
three fields without initializing the owner class, and inspects the real writer
bytecode with ASM to verify argument order. Its fake-field tests separately
check reflection reads, cache reuse, and failure behavior.

Static evidence establishes field identity and ordering for this artifact.
Live display timing and future client versions require separate validation.
