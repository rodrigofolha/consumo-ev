# Consumo EV: registro de consumo do Geely EX2 (Android + Android Auto)

App pessoal que grava suas viagens e calcula o consumo real (kWh e kWh/100 km).

**O que ele registra, a cada ~2 segundos, num CSV:**

- GPS do celular: posição, velocidade, altitude (suavizada), distância, subida e descida acumuladas
- Dados do carro via Android Auto, se a multimídia enviar: % da bateria, autonomia, velocidade e odômetro
- % da bateria que você digitar (plano B, caso o carro não envie)

**Onde aparece:**

- No celular: tela com os valores ao vivo, campo para digitar o %, lista de viagens com resumo e botão "Enviar CSV"
- No Android Auto: tela "Consumo EV" com bateria, viagem, movimento, diagnóstico e botão Iniciar/Parar

---

## 1. Gerar o APK

### Opção A: GitHub (sem instalar nada no computador)

1. Crie uma conta em github.com (se não tiver) e um repositório **privado** novo, ex.: `consumo-ev`.
2. No repositório, clique em **Add file → Upload files** e arraste **todo o conteúdo** desta pasta
   (inclusive a pasta oculta `.github`). Confirme com **Commit changes**.
   - Dica: se o navegador não mostrar a pasta `.github`, crie o arquivo manualmente em
     **Add file → Create new file** com o nome `.github/workflows/build.yml` e cole o conteúdo.
3. Abra a aba **Actions**. A compilação "Compilar APK" começa sozinha (leva uns 5 min).
4. Quando ficar verde, o APK aparece em **Releases → "Consumo EV (última versão)" → ConsumoEV.apk**
   (`https://github.com/<seu-usuario>/<repositorio>/releases/latest`).
   A cada novo envio de código, essa versão é atualizada sozinha.

### Opção B: Android Studio

1. Instale o Android Studio e abra esta pasta (**File → Open**).
2. Espere o Gradle sincronizar e use **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
3. O APK fica em `app/build/outputs/apk/debug/app-debug.apk`.
   Ou ligue o celular por USB (com depuração USB ativada) e clique em ▶ Run.

## 2. Instalar no celular

1. Passe o `app-debug.apk` para o celular e abra o arquivo.
2. Permita "instalar apps desconhecidos" quando o Android pedir.
3. Abra o **Consumo EV** e aceite **localização** e **notificações**.

## 3. Liberar no Android Auto (uma vez só)

Apps instalados fora da Play Store só aparecem no carro com o modo desenvolvedor:

1. No celular: **Configurações → Dispositivos conectados → Preferências de conexão → Android Auto**
   (ou procure "Android Auto" nas configurações).
2. Role até o fim e toque **10 vezes em "Versão"** até aparecer o aviso do modo desenvolvedor.
3. Menu **⋮ → Configurações do desenvolvedor → marque "Fontes desconhecidas"**.
4. Conecte o cabo no carro. O **Consumo EV** deve aparecer na lista de apps do Android Auto.
5. Na primeira vez, toque em **"Permitir dados"** na tela do carro e aceite no celular (com o carro parado).

## 4. Primeiro teste: o carro envia o % da bateria?

Abra o app no Android Auto e veja a linha **Bateria** (ou a seção "Dados do carro" no celular):

| O que aparece | Significa |
|---|---|
| `Carro 78% (ok)` | O EX2 envia a bateria. A medição é automática |
| `(carro não informa)` | A multimídia não repassa o dado. Use o % manual |
| `API 1` ou `API 2` | O Android Auto do carro é antigo demais para dados do veículo. Use o % manual |
| `sem permissão` | Toque em "Permitir dados" e aceite no celular |

Mande uma foto dessa tela que eu ajusto o app ao que o carro realmente oferece.

## 5. Usando numa viagem

1. Antes de sair, toque em **Iniciar viagem** (no celular ou no carro).
2. Se o carro não envia a bateria, digite o % do painel em **Registrar** logo no início.
3. Durante a viagem, registre o % de novo quando quiser (ex.: a cada parada). Cada registro vira um marcador no CSV.
4. Ao chegar, registre o % final e toque em **Parar viagem**.
5. O resumo aparece em "Viagens gravadas". **Enviar CSV** manda o arquivo por WhatsApp, e-mail, Drive etc.

## Bateria pela nuvem Geely (sem Android Auto)

O Android Auto não aceita apps instalados fora da Play Store. Por isso o app também lê a bateria
pela **mesma nuvem do app Geely**, já que o EX2 Max manda os dados pela internet dele.

1. Na tela inicial do app, toque em **Conectar conta Geely**.
2. Digite o e-mail da conta, toque em **Receber código por e-mail** e resolva o captcha.
3. Digite o código que chegou no e-mail e toque em **Entrar e configurar o carro**.
4. Se no fim aparecer a bateria e o odômetro, está pronto. Durante a gravação, o app consulta a nuvem a cada 60 s.

Cuidados:

- **Não é oficial.** O protocolo vem da integração open source
  [Geely Connect](https://github.com/YossiKon/geely-connect) (MIT) e pode parar de funcionar se a Geely mudar algo.
- O **app Geely do celular pode pedir login de novo** depois que este app se conectar.
- O certificado do app dá acesso ao carro pela nuvem. Ele fica só na área privada do app, sem backup.
- O "Registro" da tela da conta mostra cada passo. Se algo falhar, mande um print dele.

## Monitor automático de trajetos (recomendado)

Com a conta Geely conectada, toque em **Ligar monitor**. A partir daí o app registra sozinho
cada trajeto do carro, **sem precisar do celular no carro** e sem tocar em nada:

- Com o carro parado, consulta a nuvem a cada 10 min. Andando, a cada 1 min
  (o EX2 manda dados a cada ~2 min enquanto anda).
- O trajeto começa quando o odômetro sobe. Para terminar, o app olha se o carro está **ligado ou desligado**
  no último envio: desligado e quieto por 15 min = chegou; **ligado e em silêncio = estrada sem sinal**, e o
  trajeto continua aberto por até 4 h. Se o carro começa a carregar logo depois de chegar, a chegada vale
  pelo momento em que o odômetro parou, sem contar a recarga.
- Trechos sem sinal não alteram o total da viagem (saída parada × chegada). Só diminuem o detalhe no meio;
  o resumo mostra o maior trecho sem sinal. Em viagens longas, toque também em **Iniciar viagem** (GPS do celular):
  o GPS funciona sem internet e registra percurso, velocidade e altitude nesses trechos.
- Também guarda, se o carro informar, o consumo do **computador de bordo** (kWh/100 km com casas decimais).
- Cada trajeto vira uma linha em **trajetos.csv** (km, % inicial e final, kWh, kWh/100 km, velocidade média,
  subida e descida) e um arquivo de detalhes com cada leitura (posição, altitude, bateria, autonomia).
- Uma notificação avisa quando um trajeto é registrado.

Para o Android não "adormecer" o monitor, toque em **Liberar funcionamento em segundo plano**.
Em celulares Samsung, também vale: Configurações → Bateria → Limites de uso em segundo plano →
**Apps que nunca entram em suspensão** → adicionar o Consumo EV.

Limitação: o % da bateria vem em números inteiros (1% ≈ 0,4 kWh). Trajetos curtos têm margem grande;
somando vários trajetos, a média fica precisa.

## Ajuste importante: capacidade da bateria

O cálculo de kWh usa **% gasto × capacidade útil**. O valor padrão é **39,4 kWh**.
Confirme a capacidade da **sua** versão no manual ou na ficha técnica e corrija no app se for diferente
(as versões novas do EX2 têm bateria maior).

## Limitações

- **Resolução do %:** se o carro mostra % inteiro, cada 1% ≈ 0,4 kWh. Em viagens curtas (< 30 km) o erro é grande.
  Em viagens longas fica preciso.
- **Altitude do GPS** é ruidosa. O app suaviza e ignora variações < 3 m, mas subida e descida são aproximadas.
- **Bateria do celular:** GPS contínuo gasta bateria. Deixe o celular carregando no cabo do Android Auto.
- **Iniciar pelo carro:** em alguns celulares o Android bloqueia o início da gravação pela tela do carro.
  Se aparecer "use o celular", inicie pelo celular (depois dá para parar pelo carro ou pela notificação).

## Colunas do CSV

`timestamp, tempo_s, lat, lon, precisao_m, vel_gps_kmh, altitude_m, altitude_suave_m, distancia_km,
subida_acum_m, descida_acum_m, bateria_carro_pct, autonomia_carro_km, vel_carro_kmh, odometro_km,
bateria_manual_pct, evento`

`evento` marca `inicio`, `fim` e `bateria_manual` (quando você registrou um %).

## Estrutura do código

```
app/src/main/java/br/dev/consumoev/
  MainActivity.kt          tela do celular
  TripRecorderService.kt   gravação em segundo plano (GPS + CSV)
  LiveState.kt             estado ao vivo compartilhado
  TripFiles.kt             arquivos CSV + resumo da viagem
  Util.kt                  formatação, cálculo de consumo, configurações
  car/
    ConsumoCarAppService.kt  entrada do Android Auto
    CarDataCollector.kt      leitura de bateria/velocidade/odômetro do carro
    MainCarScreen.kt         tela no Android Auto
```
