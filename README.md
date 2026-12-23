# Scanner YGO (Android)

App Android que escaneia cartas de Yu-Gi-Oh! do TCG pela câmera, uma atrás da outra, e monta uma
planilha com quatro dados de cada carta: **nome, idioma, edição e raridade**. Com internet, traz também o
**valor estimado** de cada uma, pelos preços do [MYP Cards](https://mypcards.com).

Versão 1.6, com a base de 23/12/2026: 14.402 cartas, 16.851 artes e 41.054 edições.

Escanear funciona **sem internet**: a base de cartas e o leitor de texto vão dentro do app. A internet
serve para buscar os valores, e essa busca pode ser desligada em Ajustes. O leitor de texto do Google
(ML Kit) também pode enviar estatísticas de uso ao Google quando há conexão. O app não salva fotos.

## Instalar ou atualizar

Precisa de Android 8 ou mais novo.

1. No celular, baixe o `ScannerYGO.apk` da [versão mais recente](../../releases/latest) e toque nele.
2. Permita "instalar apps desconhecidos" para o app que abriu o arquivo.
3. Na primeira vez que abrir, permita a câmera.

**Instalar por cima da versão anterior mantém a coleção.** Na primeira vez com internet, o app busca o
valor das cartas que já estavam nela. Vindo da 1.3, ele também:

- troca pelos nomes oficiais as raridades que a base antiga escrevia de outro jeito, e reabre a
  pergunta quando o que estava salvo não era uma raridade ("New", "2", "Reprint"...);
- atualiza o nome das cartas que mudaram de nome;
- oferece marcar para conferir as cartas cuja edição ganhou raridades na base nova.

A planilha de antes fica guardada em **Coleção > menu > Cópias e levas**.

**Desinstalar o app apaga a coleção.** Compartilhe ou salve a planilha antes.

## Escanear

Encaixe a carta na moldura, em pé ou de cabeça para baixo. Quando ela for salva, tire e coloque a
próxima. Uma segunda cópia igual é salva de novo depois que a primeira sai da frente da câmera.

| Cor da moldura | O que está acontecendo |
|---|---|
| branca | esperando uma carta |
| azul | identificando a carta |
| âmbar | lendo o código da edição, por até 4 segundos |
| verde | salva: pode colocar a próxima |
| vermelha | o app não reconheceu a carta |

O som e a vibração dizem o resultado sem precisar olhar: **um toque** quando a carta está completa,
**dois** quando falta conferir algum dado.

**Se faltar um dado, a carta é salva assim mesmo** e o app pergunta na hora: qual é a edição, o
idioma ou a raridade. Responda com um toque, ou toque em "Depois" e siga escaneando. O que ficou em
aberto aparece em "A conferir", na coleção.

**Quando o app não consegue identificar**, uma faixa no alto diz o motivo e o que fazer. Por exemplo:

- "Imagem tremida. Segure o celular e a carta parados."
- "Há reflexo sobre a arte. Incline um pouco a carta. A arte lembra a de Dark Magician."
- "Ainda não li o código, logo abaixo da arte. Deixe-o em foco e sem reflexo."
- "Não conheço esta arte, e o nome e o código não bastaram. Toque em Buscar e diga qual é a carta."

A faixa traz também um botão: **Salvar já**, para não esperar a leitura do código, ou **Buscar**.

| Botão | O que faz |
|---|---|
| Lanterna, zoom, pausa | O zoom ajuda celulares que não focam de perto: afaste o celular e use 1,5× ou 2× |
| Buscar | Acha a carta pelo nome, em qualquer idioma do TCG. Vale também o nome antigo de cartas que mudaram de nome |
| Editar | Corrige a carta, a edição, o idioma ou a raridade da última salva |
| +1 cópia | Salva mais uma igual à última, sem escanear |
| Desfazer | Apaga a última carta salva. Tocando de novo, a anterior |
| Engrenagem | Ajustes |

Para focar, toque na carta. Para o código sair nítido: carta grande na moldura, luz de lado e fundo
liso.

## Cartas com mais de uma arte

A base tem todas as artes do TCG que o YGOPRODeck e o Yugipedia conhecem, inclusive as alternativas.
Além disso:

- **Arte que não está na base:** o app identifica a carta pelo nome e pelo código, ou pela senha de 8
  números do canto inferior, e guarda a arte para reconhecer sozinho da próxima vez. Se não conseguir
  ler, toque em **Buscar** e diga qual é a carta: ele aprende do mesmo jeito.
- **Cartas diferentes com a mesma arte** (Polymerization e Fusion Party!, Umi e Mythic Depths...): o
  nome ou o código decide. Se não der para ler, o app pergunta qual das duas é.

## Cartas com mais de uma raridade

Quando a edição saiu em mais de uma raridade, o app mostra **todas** como botões. A câmera não
distingue o brilho da carta, então essa resposta é sempre sua.

- Em **Editar**, "Outra raridade…" lista todas as raridades do TCG, se a sua carta tiver uma que a
  base não conhece.
- Em **Ajustes**, dá para trocar a pergunta por "Usar a mais comum" e corrigir só as especiais.

As reimpressões de 25 anos (LOB, MRD, SRL, PSV, DCR, IOC e LC01) repetem os códigos das coleções
originais. O app tenta diferenciar pela linha de copyright e, se não conseguir, pergunta "original ou
reimpressão?".

## Valor estimado

É o **preço médio da carta no MYP Cards**. Aparece na carta que acabou de ser escaneada, em Editar, na
coleção, com a soma no alto, e na planilha. Tocar no valor da última carta, ou em "Ver no MYP Cards" em
Editar, abre a página dela no site.

O que o site informa aos apps é a **mediana** dos anúncios: metade custa mais, e metade custa menos. Um
anúncio fora do comum quase não a muda. Ela pode ser diferente do "Preço médio" escrito na página da carta,
que o site deixou de informar aos apps em 23/12/2026.

O site só informa a mediana de **uma versão de cada edição**, em geral a mais vendida: uma raridade, um
idioma e um estado. Quando não é a versão igual à sua, o app avisa:

| O que aparece | O que quer dizer |
|---|---|
| R$ 155,00 | o preço médio de uma igual à sua, em estado de nova (NM) |
| R$ 59,99, média em inglês | a média é da mesma carta em outro idioma |
| R$ 0,78, média de usada (SP) | a média é de cartas usadas, com o estado entre parênteses |
| sem média, menor R$ 11,00 | não há média para a sua raridade: é o menor preço à venda, que fica **fora da soma e da planilha** |
| R$ 11,00 a R$ 370,00, menores preços | a raridade ou a coleção está em aberto: responda para ter o valor |
| sem anúncio | não há essa carta à venda no MYP Cards agora |
| a buscar | o app ainda não consultou |

**Quanto demora:** o MYP Cards aceita 10 consultas por minuto de cada tipo, e o app faz duas por carta
diferente, lado a lado: uma acha os anúncios, e a outra, o preço médio. A que você
acabou de escanear passa na frente. Uma coleção de 100 cartas diferentes leva uns 12 minutos, com o app
aberto.

**Para ir mais rápido:** com uma chave de acesso são 60 consultas por minuto, e as mesmas 100 cartas
levam uns 2 minutos. A chave é gratuita: peça a sua em
[mypcards.com/acesso-api](https://mypcards.com/acesso-api), com a sua conta do site, e cole-a em
**Ajustes > Usar uma chave**. Ela é pessoal e fica só no celular: não vai para a planilha nem para o
relatório.

Os preços ficam guardados e são consultados de novo depois de 7 dias, ou quando você toca em **Coleção >
menu > Atualizar valores**.

**O que sai do celular:** só o nome da carta, o código da edição ou o número do produto no site e, se você
usar uma, a sua chave. Tudo vai apenas para o MYP Cards. Se não quiser consultar nada, desligue "Buscar no MYP Cards" em **Ajustes**: os
valores e a coluna da planilha somem.

## Coleção

Toque numa carta para editar. Segure para selecionar várias e mudar o idioma ou a raridade de todas,
ou excluir. Em **A conferir**, as respostas aparecem na própria lista.

No menu:

- **Compartilhar planilha** e **Salvar planilha em…**
- **Ordenar**, inclusive pelo valor, e **Atualizar valores**
- **Começar nova leva**: guarda a coleção atual e recomeça vazia.
- **Cópias e levas**: as levas encerradas e uma cópia de cada um dos últimos 15 dias de uso. Podem ser
  somadas à coleção ou ficar no lugar dela.
- **Importar planilha**: aceita a do próprio app, também depois de editada no Excel.

A planilha é separada por `;` e abre direto no Excel em português:

| nome | idioma | edicao | raridade | valor_myp |
|---|---|---|---|---|
| Dark Magician | Português | LOB-PT005 (Legend of Blue Eyes White Dragon (25th Anniversary Edition)) | Ultra Rare | 155,00 |

- Cada carta é uma linha: 3 cópias são 3 linhas.
- `valor_myp` é o preço médio em reais, só o número, para somar no Excel. Fica vazio quando não há um:
  edição ou raridade em aberto, carta sem média, sem anúncio ou ainda não consultada. Ao importar
  uma planilha, o app ignora essa coluna e usa os preços que ele mesmo buscou.
- O que não foi identificado fica vazio. Uma escolha em aberto aparece como
  "Common / Ultra Rare (escolha)". O app avisa antes de compartilhar uma planilha assim.
- O arquivo fica em `Android/data/app.ygoscanner/files/colecao.csv`.

## Idioma

Vem das letras do código da edição ou, se ele não for lido, do texto da carta:

| Letras no código | Idioma |
|---|---|
| EN, E, A, AE ou nenhuma (`LOB-001`) | Inglês |
| PT, P | Português |
| SP, S | Espanhol |
| FR, F, C | Francês |
| DE, G | Alemão |
| IT, I | Italiano |

Se o código e o texto discordarem, ou se nenhum dos dois for lido, o app pergunta.

## Quando uma carta não escaneia

Em **Ajustes > Compartilhar relatório** sai um texto com o que o scanner leu nas últimas cartas desde
que o app abriu. É o melhor ponto de partida para investigar uma falha: ele mostra a arte mais
parecida, o que foi lido e por que não bastou. O relatório só sai do celular se você compartilhar.

## Limitações

- Uma carta por vez, dentro da moldura.
- Só cartas do TCG: as exclusivas do Japão (OCG) e as de Rush Duel ficam de fora.
- Heavy Metalmorph (MZMC) não tem imagem em nenhuma fonte. Ela só é reconhecida pelo texto ou por
  Buscar.
- 21 edições não têm raridade conhecida nas fontes. Nelas, escolha em Editar.
- O app não avalia o estado da sua carta, nem se ela é de 1ª edição: o valor não leva isso em conta.

---

# Para quem mantém o projeto

## De onde vem a base

[build_index.py](build_index.py) junta:

1. **[YGOPRODeck](https://ygoprodeck.com/api-guide/)**: cartas, artes, edições e raridades.
2. **[Yugipedia](https://yugipedia.com)** (textos sob licença
   [CC BY-SA](https://creativecommons.org/licenses/by-sa/4.0/)): a página de cada carta, com todas as
   artes e impressões, e as listas de edição de todas as regiões do TCG.

As fontes erram, então elas são conferidas uma contra a outra:

- cada arte é comparada com a da carta inteira: o YGOPRODeck tem recortes trocados entre cartas;
- raridades passam por uma tabela de nomes oficiais ([rarities.py](rarities.py)), e o que não é
  raridade é descartado;
- as raridades de uma edição valem para todos os idiomas dela. Quando as duas listas do Yugipedia (a da
  edição e a da carta) concordam, valem elas; se não, vale a soma de todas as fontes, porque é melhor
  uma opção a mais do que a raridade errada sem perguntar;
- um código que as fontes dão a cartas diferentes fica com a que mais fontes confirmam.

Cada execução grava três relatórios na raiz, comparando com a base anterior:

| Relatório | O que lista |
|---|---|
| `varredura_artes.csv` | artes que faltavam, e as de cartas novas |
| `varredura_raridades.csv` | edições que ganharam raridades: antes e agora |
| `cartas_faltando.csv` | cartas do TCG sem nenhuma imagem para reconhecer |

## De onde vêm os preços

Da [API pública do MYP Cards](https://mypcards.github.io/mypcards-api), e só dela: o app não lê as páginas
do site. Duas regras valem para qualquer mudança no app:

- onde aparece um preço, precisa estar escrito que ele vem do MYP Cards, com um link para
  https://mypcards.com. Sem isso, o acesso pode ser pausado;
- são 10 consultas por minuto sem chave e 60 com uma. A chave é de cada pessoa: nunca ponha uma no código.

| Arquivo | O que faz |
|---|---|
| `Myp.java` | faz a consulta e lê a resposta |
| `Prices.java` | escolhe o que consultar, uma carta por vez, e o que fazer quando não há resposta |
| `core/Pace.java` | espera o tempo certo entre as consultas |
| `core/PriceBook.java` | guarda as respostas e acha o anúncio que corresponde a cada linha |

A consulta é pelo nome da carta, que traz todas as edições de uma vez. O que o nome não traz é consultado
pelo código da edição. O preço médio é outra consulta, uma por produto (`/produto/{id}/historico`), com
limite próprio, e só é pedido quando a raridade já está definida.

As respostas ficam em `precos.tsv`, na pasta privada do app; se o arquivo se perder, elas são buscadas de
novo.

## Atualizar a base e gerar o APK

É preciso ter Python 3.10 ou mais novo, JDK 17 e Android SDK (plataforma 35). Na primeira vez:

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
$env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"    # a pasta do Android SDK
```

Depois, a cada versão:

```powershell
.\.venv\Scripts\python.exe build_index.py       # aproveita o que foi baixado há menos de 7 dias
.\.venv\Scripts\python.exe export_android.py    # leva a base para android/app/src/main/assets

$env:JAVA_HOME="$env:LOCALAPPDATA\ygo-android-tools\jdk-17"    # a pasta do JDK 17
cd android
.\gradlew.bat assembleRelease                   # app/build/outputs/apk/release/app-release.apk
```

Antes de gerar, aumente `versionCode` e `versionName` em
[android/app/build.gradle](android/app/build.gradle).

O que vem dos sites fica em `data/cache` e `data/images`. As duas pastas podem ser apagadas: os hashes das artes ficam em `data/hashes.npz`, e só as imagens de cartas novas são baixadas.
Não apague `data/cards.json`: ele guarda os nomes antigos das cartas, que não dá para refazer do zero.

**Assinatura:** o APK é assinado com `android/scanner-ygo.jks`, com a senha em
`android/keystore.properties`. **Guarde uma cópia dos dois e não os compartilhe.** Sem essa chave não dá
para atualizar o app instalado: seria preciso desinstalar, o que apaga a coleção.

## Como o código está organizado

| Onde | O que tem |
|---|---|
| `*.py` na raiz | monta a base; cada arquivo explica no topo o que faz |
| `android/.../core` | reconhecimento, regras, coleção e preços, em Java puro, sem nada do Android |
| `android/.../ygoscanner` | câmera, telas, ajustes e a conversa com o MYP Cards |

O caminho de um quadro da câmera:

1. `FrameAnalyzer` recebe o quadro, e `CardLocator` acha a carta nele.
2. `CardHasher` calcula o hash da arte (pHash + dHash, 512 bits), e `ArtMatcher` procura as parecidas.
3. O ML Kit lê o nome, o código, a senha e o texto. `CodeReader` e `NameIndex` procuram na base o que
   foi lido, tolerando letras trocadas.
4. `Evidence` soma os pontos da arte e do texto para cada carta candidata.
5. `ScanEngine` decide quando salvar, e `EntryRules` monta a linha e as perguntas.
6. `CollectionStore` grava num arquivo temporário, que só substitui a planilha depois de completo.

## Testes

```powershell
.\.venv\Scripts\python.exe -m unittest discover tests    # montagem da base (15 testes)
cd android; .\gradlew.bat testDebugUnitTest              # reconhecimento, coleção, preços e telas (192 testes)
```

Os testes de tela abrem as telas de verdade no PC, com o Robolectric. Com `-Pshots=pasta`, salvam uma
foto de cada uma. Nenhum teste vai à internet, a não ser com `-Plive`: aí um deles faz quatro consultas ao
MYP Cards, para ver se a API ainda responde do mesmo jeito.

Medições do reconhecimento, feitas no PC com a versão 1.4 (as seguintes reconhecem do mesmo jeito):

| Medição | Certas | Pergunta entre cartas de arte igual | Não reconhecidas | Erradas |
|---|---|---|---|---|
| Base inteira: 14.390 imagens da carta completa | 14.327 | 62 | 1 | 0 |
| 2.236 fotos simuladas de cartas com mais de uma arte | 2.196 | 33 | 7 | 0 |
| As mesmas 2.236 na versão 1.3 | 1.678 | não perguntava | 491 | 67 |

Em 140 leituras simuladas do começo ao fim, com o leitor de texto do Windows no lugar do ML Kit, 106
saíram completas, 34 perguntaram a edição e nenhuma saiu errada.

Com respostas reais do MYP Cards, em 23/12/2026: os 700 produtos de uma amostra têm a edição na base. De 97
cartas sorteadas, em português, 65 tinham um anúncio igual (na 1.5, pelo menor preço), 16 só em outro idioma, 4 só usadas, 11 não
tinham anúncio e 1 só é achada pelo código da edição.

**Falta conferir num celular:** a câmera, a leitura pelo ML Kit, a velocidade real e a busca dos valores. Os
limites que decidem se a imagem está escura, com reflexo ou sem foco foram ajustados só com imagens
simuladas e estão marcados `[SUPOSIÇÃO]` em `ImageCheck.java` e `CardLocator.java`.

---

Aplicativo não oficial, sem ligação com a Konami. Yu-Gi-Oh! é marca da Konami e de Kazuki
Takahashi/Shueisha.
