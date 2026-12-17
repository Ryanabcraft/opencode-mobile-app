# OpenCode Mobile (de verdade)

OpenCode rodando **nativo no celular**, sem depender de PC.

Diferente dos apps mobile que só pareiam com o computador, este app
embute o runtime do [opencode-for-celular](https://github.com/Ryanabcraft/opencode-for-celular):
o binário oficial do OpenCode transplantado para o Bun Android, com
shim de seccomp/heap-tagging. Na primeira abertura o app baixa o
runtime pré-montado, sobe `opencode serve` em localhost e abre a
interface. Tu escolhe a pasta do projeto e programa direto no celular.

- `targetSdk 28` de propósito: do Android 29 em diante é proibido
  executar binários da pasta de dados do app. Por isso o APK é
  distribuído pelo GitHub, não pela Play Store.
- Build sem Gradle: `bash build.sh` (aapt2 + javac + d8).
