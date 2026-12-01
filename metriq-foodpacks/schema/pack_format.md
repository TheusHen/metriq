# Formato do pack

TSV com cabeçalho opcional. Colunas, nesta ordem:

| # | Coluna | Unidade |
|---|---|---|
| 0 | name | — |
| 1 | brand | — |
| 2 | category | — |
| 3 | barcode | GTIN/EAN |
| 4 | kcal | kcal/100 g |
| 5 | protein | g/100 g |
| 6 | fat | g/100 g |
| 7 | carbs | g/100 g |
| 8 | fiber | g |
| 9 | sugar | g |
| 10 | sodium | mg |
| 11 | saturatedFat | g |
| 12 | transFat | g |
| 13 | cholesterol | mg |
| 14 | potassium | mg |
| 15 | calcium | mg |
| 16 | iron | mg |
| 17 | magnesium | mg |
| 18 | zinc | mg |
| 19 | vitaminA | mcg |
| 20 | vitaminC | mg |
| 21 | vitaminD | mcg |
| 22 | vitaminB12 | mcg |
| 23 | omega3 | g |
| 24 | servingLabel | — |
| 25 | servingGrams | g |
| 26 | source | proveniência da fonte dos nutrientes |

Campos vazios significam "desconhecido". O app preserva a cobertura de kcal/proteína/gordura/carboidrato e identifica dados parciais na busca; valores ausentes não devem ser tratados como medições de zero.

Fósforo não é rastreado: não existe coluna para ele neste formato de 27 colunas, e
os conversores USDA/FDC não mapeiam o nutriente 1091. Mapeá-lo exigiria uma
migração do schema e do parser do app.

Packs legados com 26 colunas (sem fonte explícita) continuam aceitos pelo importador. O leitor da seed embutida também mantém compatibilidade com os antigos packs de 12 colunas.
