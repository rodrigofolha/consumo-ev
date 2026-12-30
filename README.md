# Consumo EV

Diário de viagens e recargas do Geely EX2 no Android. O app lê a bateria e o odômetro pela mesma nuvem do
aplicativo da Geely e anota cada viagem e recarga sozinho, sem o celular no carro.

## Instalar

1. No celular, abra `https://github.com/rodrigofolha/consumo-ev/releases/latest` e baixe **ConsumoEV.apk**.
2. Instale por cima da versão atual. A conta, as viagens e os ajustes continuam.
3. Em Ajustes, confira se **Funcionar em segundo plano** está liberado. Em celulares Samsung, vale também:
   Configurações, Bateria, Limites de uso em segundo plano, **Apps que nunca entram em suspensão**, Consumo EV.

## Telas

- **Carro.** Bateria, autonomia pelo seu consumo e pelo painel, odômetro, km do mês, até onde vai com a bateria de agora
  (cidade e estrada), última viagem e última recarga.
- **Diário.** Viagens e recargas em ordem de tempo. O trilho à esquerda é a
  bateria de 0 a 100%: verde nas viagens, azul nas recargas.
- **Viagem.** Bateria e relevo no mesmo gráfico (deslize o dedo), consumo por parte do caminho e percurso.
  O pontilhado marca trecho sem sinal. Toque no local de saída ou chegada para dar um nome.
- **Consumo.** Média, cidade x estrada, alcance com 100% e velocidade x consumo.
- **Custos.** Economia em relação à gasolina nos últimos 30 dias, gasto por mês ou por fatura do cartão e custo total.
- **Ajustes.** Conta Geely, registro automático, capacidade da bateria, tarifa de casa, unidade, lugares e arquivos.

## Recargas

O app detecta a recarga quando a bateria sobe com o carro parado e pergunta o valor numa notificação. Dá para usar a
tarifa de casa, marcar como grátis ou registrar à mão em **Nova recarga**. Se a bateria subiu e nada foi registrado, o
diário mostra o ponto e oferece registrar.

O custo de cada viagem usa o preço médio da energia que estava na bateria naquele momento.

## Custos

- **Economia.** Compara a energia usada nas viagens com a gasolina que outro carro gastaria nos mesmos km. Você informa o
  preço do litro e quantos km por litro ele faz.
- **Fatura.** Toque em **Por mês** e digite o dia em que a fatura do cartão fecha. Sem isso, vale o mês do calendário.
- **Custo total.** Soma pedágio, estacionamento, seguro, IPVA, manutenção e outros. Para parcelas, informe em quantos meses
  o valor se repete. Um pedágio adicionado dentro da viagem entra também no custo dela.

A tarifa de casa vezes a energia da bateria não inclui a perda do carregador. Com o valor pago ou os kWh do carregador na
recarga, a conta fica completa.

## Agrupar viagens

No fim do diário, toque em **Agrupar viagens** e escolha o primeiro e o último trecho. Tudo entre eles vira uma viagem só.
**Desagrupar**, dentro dela, desfaz sem apagar nada.

## Bateria do celular e notificações

- Com o carro parado há mais de 1 h, o app lê a nuvem a cada 30 min. Em viagem, lê uma vez por envio do carro (2 min) e vai
  espaçando quando o carro fica em silêncio.
- O sensor de movimento do celular e a conexão com o Android Auto adiantam a leitura, para pegar o começo da viagem. Não usa GPS.
- A notificação fixa é silenciosa e só muda quando a situação do carro muda. Se você a dispensar, ela não volta a cada leitura.
- Em Ajustes, **Notificações**, dá para desligar cada tipo. "Valor das recargas" é a que pergunta quanto custou.

## Estrada sem sinal

O carro só manda dados quando tem sinal (a cada 2 min, andando). O total da viagem não muda, porque compara saída e
chegada. Para ter percurso, velocidade e altitude nesses trechos, leve o celular e toque em **Gravar percurso**: o GPS
funciona sem internet, e o app junta as duas coisas na mesma viagem.

## Precisão

- A Geely informa a bateria em % inteiro. Viagens que gastam menos de 10% aparecem com ≈, e as que gastam menos de 2%
  não têm consumo calculado. Agrupar viagens curtas melhora o número.
- Os kWh vêm de % x **capacidade útil** (padrão 39,4 kWh). Confira a da sua versão em Ajustes.
- "Carregando" e "ligado" dependem de campos que variam entre modelos da Geely.

## Bom saber

- A leitura pela nuvem **não é oficial** e pode parar se a Geely mudar algo. Protocolo adaptado de
  [Geely Connect](https://github.com/YossiKon/geely-connect) (MIT).
- Os dados ficam só no celular. Desinstalar apaga tudo: use Ajustes, Arquivos, **Enviar todos os dados** antes.
- O mapa usa imagens do OpenStreetMap (gratuito, sem chave), guardadas no celular depois da primeira vez. O servidor deles
  recebe a região vista, não a viagem. Mapa © contribuidores do OpenStreetMap.
- Os nomes de rua e bairro vêm do serviço de endereços do Android, que recebe as coordenadas dos locais.
- A tela para Android Auto existe, mas o Android Auto só aceita apps instalados pela Play Store.

## Para mexer no código

```
app/src/main/assets/ui/        telas (HTML, CSS e JS, sem internet); dados.js faz todas as contas
app/src/main/java/.../
  MainActivity.kt, UiBridge.kt janela e o que as telas podem pedir ao Android
  monitor/                     registro automático: viagens, recargas e arquivos
  geely/                       conta e leitura pela nuvem
  TripRecorderService.kt       gravação com o GPS do celular
  car/                         tela do Android Auto
teste/                         contas de custos, dados de exemplo e teste num celular virtual
```

Cada envio para `main` gera o APK e atualiza a versão para baixar. Enviar para um ramo `tela-...` abre o app num celular
virtual com dados de exemplo e guarda as fotos das telas no resultado (também dá para iniciar em Actions).

Fonte das telas: Overpass (SIL Open Font License), em `assets/ui/Overpass-OFL.txt`.
