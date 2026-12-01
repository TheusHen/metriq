# foodpacks

Dados de alimentos para o Metriq, processados de fontes abertas.

- **USDA FoodData Central** — CC0
- **Open Food Facts** — ODbL (atribuição obrigatória; dados derivados também ODbL)

O app funciona offline com cerca de 7.800 alimentos do USDA SR Legacy e os produtos com código de barras do seed original. Packs extras são opcionais. Os packs de 27 colunas incluem a fonte nutricional; o formato legado de 26 colunas continua aceito.

## Formato

Ver `schema/pack_format.md`.

IDs de nutrientes mapeados (em `scripts/process_usda.py`, `scripts/convert_expanded.py`
e `config/usda_nutrients.yaml`) precisam corresponder a colunas de `common.FIELDS`.
Fósforo (USDA/FDC id 1091) **não é rastreado**: o pack não tem coluna para esse
campo e adicioná-lo exigiria migrar também o parser do app. Qualquer mapeamento
para um campo inexistente é descartado silenciosamente por `write_pack`; o teste
`tests/test_mapping_fields.py` guarda isso.

## Uso

```bash
python scripts/download_off.py --out data/off.csv.gz
python scripts/process_off.py --input data/off.csv.gz --out packs/off-global.tsv
python scripts/merge_packs.py --inputs packs/base.tsv packs/off-global.tsv --out packs/merged.tsv
python scripts/generate_manifest.py --packs packs --out packs/manifest.json
```

## Pack offline embutido

`python scripts/build_offline_pack.py` baixa o SR Legacy público do USDA FoodData Central, converte os registros com dados completos de macros, combina com os alimentos seed e gera até 10.200 linhas dentro do limite de 2 MB, com a proveniência na coluna final. O download não requer API key; a fonte é o arquivo oficial de abril de 2018. O app atualiza a seed por migração lógica e importa em lotes em segundo plano para não bloquear a abertura da interface.

## Pack embutido expandido

Gera `core-data/src/main/assets/foods.tsv` (27 colunas) a partir de USDA FoodData
Central (Foundation / SR Legacy / Branded) e de uma amostra do Open Food Facts:

```bash
python scripts/build_expanded_pack.py
# FDC_API_KEY (ou USDA_API_KEY) substitui o DEMO_KEY padrão
```

O script deduplica por código de barras/nome, limita o pacote a ~3000 alimentos
básicos + ~200 produtos com barcode, e **só substitui** `foods.tsv` se a geração
completa e a validação de tamanho (<2 MB) passarem. `scripts/convert_expanded.py`
contém apenas funções puras, testadas sem rede.

Testes: `python -m pytest tests -q`

## Publicação de packs (para o downloader do app)

O workflow `.github/workflows/build-food-packs.yml` cria uma release com tag
`packs-YYYY-MM` (ex.: `packs-2026-11`) contendo `manifest.json` e todos os
`packs/*.tsv`. Para o repositório `TheusHen/metriq`, o downloader deve usar:

- Release: `https://github.com/TheusHen/metriq/releases/tag/packs-YYYY-MM`
- Manifesto: `https://github.com/TheusHen/metriq/releases/download/packs-YYYY-MM/manifest.json`
- Packs: `https://github.com/TheusHen/metriq/releases/download/packs-YYYY-MM/<file>`

Onde `<file>` vem de cada entrada `packs[].file` do manifesto (por exemplo
`off-global.tsv` e `usda.tsv`). O manifesto traz `version`, `size`, `count` e
`sha256` por pack — usar esses campos para validar o download. Não usar
`/releases/latest`: as releases de APK usam outra tag (`v<versão>-r<run>`).

Nota: o workflow foi movido de `metriq-foodpacks/.github/workflows/build_packs.yml`
para `.github/workflows/build-food-packs.yml` (raiz do repositório), porque o GitHub
Actions só executa workflows na pasta `.github/workflows/` da raiz. Os passos usam
`working-directory: metriq-foodpacks`; os padrões `hashFiles()` são relativos à raiz.
