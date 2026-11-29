# Lembra Hora

Aplicativo Android de lembretes e alarmes. Crie lembretes com som personalizado e sincronize seus dados entre instalações do Lembra Hora na mesma rede local.

[![Baixar APK v1.0](https://img.shields.io/badge/Baixar-APK%20v1.0-2ea44f?style=for-the-badge&logo=android&logoColor=white)](https://github.com/jonascoesilva/lembra-hora/releases/download/v1.0/Lembra-Hora-v1.0.apk)

[Notas da release](https://github.com/jonascoesilva/lembra-hora/releases/tag/v1.0) · [Checksum SHA-256](https://github.com/jonascoesilva/lembra-hora/releases/download/v1.0/Lembra-Hora-v1.0.apk.sha256)

## Funcionalidades

- Lembretes com título, anotação, data e horário.
- Alarmes com soneca, vibração e som do sistema ou arquivo de áudio.
- Repetição diária ou por dias da semana.
- Busca por título ou anotação e seleção de vários lembretes para compartilhar.
- Envio de lembretes e sincronização de revisões, exclusões e áudios pela rede local. A importação exige confirmação do destinatário.
- Importação e exportação de backups JSON e personalização do tema.

## Capturas de tela

<table>
  <tr>
    <td align="center"><strong>Tela inicial</strong><br><img src="docs/screenshots/home.png" width="200" alt="Lista de lembretes com dados fictícios"></td>
    <td align="center"><strong>Editor de lembrete</strong><br><img src="docs/screenshots/editor.png" width="200" alt="Formulário de edição de um lembrete de demonstração"></td>
    <td align="center"><strong>Compartilhamento</strong><br><img src="docs/screenshots/compartilhar.png" width="200" alt="Tela com os modos Enviar, Receber e Sincronizar"></td>
  </tr>
</table>

## Tecnologias

Kotlin, Jetpack Compose, Material 3, Room/SQLite e DataStore. A comunicação usa LocalSend v2.2 sobre HTTPS. A sincronização entre instalações do Lembra Hora inclui revisões, exclusões e áudios verificados por SHA‑256.

## Requisitos

- JDK 17 e Android SDK Platform 34 para compilar.
- Android Studio compatível com o Gradle Wrapper do projeto ou terminal com o SDK configurado.
- Android 8.0 (API 26) ou superior para executar.

## Instalação e testes

Clone o repositório e compile o APK de depuração.

```bash
git clone https://github.com/jonascoesilva/lembra-hora.git
cd lembra-hora
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Também é possível abrir o projeto no Android Studio e executar o módulo `app`. Para validar o projeto e gerar o APK de release, rode o comando abaixo. O APK de release é gerado sem assinatura em `app/build/outputs/apk/release/`.

```bash
./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
```

A versão do aplicativo é **1.0** (`versionCode 1`).

## Compartilhar na rede local

Conecte os aparelhos à mesma rede e abra **Enviar e receber na rede local** no menu de cada um. Use **Enviar** e **Receber** para transferir lembretes selecionados ou **Sincronizar** para trocar os dados das duas instalações. A [documentação de rede local](LOCAL_SEND.md) descreve os limites, a confirmação de importação e os testes de interoperabilidade.

## Estrutura

- `app/src/main/java/` contém as telas, os alarmes, o armazenamento e a comunicação pela rede.
- `app/src/main/res/` contém textos, temas e recursos do aplicativo.
- `app/src/test/` contém os testes de protocolo, transferência HTTPS e lógica do aplicativo.
- `docs/screenshots/` contém capturas do próprio app com dados fictícios.

## Privacidade

Os lembretes ficam no armazenamento local do dispositivo. O app usa a permissão de Internet para as conexões de rede local. Os backups JSON são exportados sem criptografia. Guarde-os em local seguro. Consulte a documentação de rede local para saber como a identidade TLS e as conexões entre aparelhos são tratadas.

## Licença

O código próprio do Lembra Hora é distribuído sob a [licença MIT](LICENSE). As atribuições e licenças de terceiros estão em [NOTICE.md](NOTICE.md).
