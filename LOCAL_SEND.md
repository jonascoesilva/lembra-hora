# Compartilhamento e sincronização na rede local

O Lembra Hora usa os endpoints do **LocalSend v2.2** sobre HTTPS. Abra **Enviar e receber na rede local** no menu dos dois aparelhos conectados à mesma rede Wi-Fi ou Ethernet.

- **Enviar** permite selecionar lembretes e um destinatário. O destinatário aceita a transferência, revisa os lembretes e confirma a importação. Entre instalações do Lembra Hora, o remetente só informa que os lembretes foram importados quando recebe a confirmação do destinatário após a gravação.
- **Receber** deixa a tela disponível para aceitar ou recusar transferências. O aplicativo espera o arquivo `lembra-hora.json` e, quando aplicável, os áudios anexos.
- **Sincronizar** troca os lembretes e as exclusões das duas instalações. Os aparelhos confirmam o envio e a resposta. Cada aparelho exibe o número de mudanças que aplicou localmente. Uma sincronização pode copiar lembretes que já existiam em um aparelho para o outro.

## Descoberta e transporte

Os pares se anunciam em UDP multicast `224.0.0.167:53317` e respondem por HTTPS em `POST /api/localsend/v2/register`. A busca complementar consulta até 512 endereços privados ou link-local da sub-rede IPv4 detectada pelo Android. O servidor começa na porta TCP 53317 e pode usar uma das oito seguintes em caso de conflito. Os endpoints usados são `register`, `info`, `prepare-upload`, `upload` e `cancel`.

O receptor solicita consentimento antes de criar a sessão de upload. Cada arquivo tem um token próprio. O servidor aceita até 100 arquivos, 64 MiB por arquivo e 256 MiB por sessão. O formato de lembretes limita o JSON a 1 MiB e o áudio gerenciado pelo app a 25 MiB por arquivo. Os uploads são gravados em arquivos temporários enquanto chegam e o SHA‑256 informado é conferido antes de concluir a transferência. A sessão incompleta expira após dois minutos. A tela pode ser reaberta após a volta da rede para redescobrir os pares.

A identidade local usa um certificado autoassinado EC P‑256 persistido no armazenamento privado. O primeiro contato usa confiança inicial autorizada pelo usuário. Os contatos seguintes verificam o SHA‑256 do certificado fixado por endereço. Use uma rede confiável e confira o aparelho que está aceitando a solicitação. A identidade privada e os certificados fixados do LocalSend ficam fora dos backups automáticos e da migração de dispositivo. Os dados de lembretes continuam sujeitos ao backup configurado no Android.

## Arquivos e confirmação

O envelope `lembra-hora.json` contém UUIDs, conteúdo, revisões e registros de exclusão. Áudios personalizados são arquivos separados com tamanho e SHA‑256. UUIDs evitam criar cópias do mesmo lembrete. Na sincronização, maior revisão prevalece. Entre revisões iguais com horários de edição diferentes, prevalece a edição mais recente. Uma exclusão de revisão igual ou maior impede que uma cópia antiga restaure o lembrete.

Entre instalações do Lembra Hora, a confirmação adicional usa o cabeçalho HTTP opcional `X-Lembra-Hora-Receipt` nas respostas de upload. Os endpoints e as cargas do LocalSend continuam interoperáveis. Um cliente genérico pode transferir o arquivo, enquanto a aplicação das revisões, exclusões e a confirmação de importação exigem outro Lembra Hora.

## Verificação e limites

- Foram validados em dois Samsung com Android 16 a descoberta automática, o compartilhamento e a sincronização nos dois sentidos, a recusa de importação, o SHA‑256 de áudios, a substituição de áudio, o reenvio sem duplicação, o conflito de edições, as exclusões e uma nova tentativa após desligar e religar o Wi-Fi na mesma rede.
- A busca complementar é limitada em redes IPv4 amplas. Uma rede de convidados com isolamento entre dispositivos pode impedir a conexão.
- A descoberta por IPv6, o modo de download e a escolha manual de conflitos estão fora dos recursos oferecidos.
- A permissão de rede local declarada para Android 17 ainda requer validação em aparelho dessa versão. A validação física atual cobre Android 16.

## Testes

Execute `./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleRelease`. A suíte inclui testes de protocolo, sockets HTTPS e confirmação de importação. Para incluir a interoperabilidade com a CLI oficial do LocalSend, execute em Linux com Python 3 e defina `LOCALSEND_CLI` para o executável da CLI (validado com 1.19.0).

```bash
LOCALSEND_CLI=/caminho/para/localsend-cli ./gradlew :app:testDebugUnitTest --rerun
```
