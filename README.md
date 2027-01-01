# Acervo Esotérico

Aplicativo Android nativo do acervo pessoal de livros de esoterismo e outras práticas do Renan, sem Google Cloud, sem login e sem cartão.

Renan escolhe os PDFs pelo seletor de arquivos do Android, abrindo o aplicativo do Drive dentro do seletor e marcando vários de uma vez na pasta **livros**. O aplicativo guarda só a permissão persistente de leitura dos arquivos escolhidos, o catálogo leve e um cache de capas em miniatura, geradas da primeira página de cada livro. Os PDFs **não** ficam no celular: ao ler, o arquivo é copiado para cache temporário pelo provedor do Drive e apagado ao fechar a leitura.

O aplicativo se atualiza sozinho pelo GitHub: ao abrir, consulta o `update.json` deste repositório e, se houver versão nova, oferece baixar e instalar o APK da release por cima da versão atual, sem desinstalar.

## Estrutura

- `app/src/main/` — código do aplicativo (seletor de arquivos, catálogo, capas, leitor sob demanda e auto-atualização)
- `app/src/main/assets/config.json` — endereço do `update.json`
- `update.json` — versão atual e link do APK na release
- `build_apk.sh` — gera o APK assinado: `./build_apk.sh 1.2.0 3`

## Nova versão

1. Gere o APK com `./build_apk.sh <versão> <código>`.
2. Publique uma release `v<versão>` com o APK anexado.
3. Atualize o `update.json` com o novo `versionCode`, `versionName` e `apkUrl`.

A chave de assinatura (`acervo.keystore`) nunca entra no repositório: ela fica só na máquina de quem gera o APK, porque trocar a chave faz o Android recusar instalar por cima da versão anterior.

## v1.8.0

Bloco das 300 opções: velocidade de leitura e meta diária, filtro de luz azul, contraste, inversão e corte de margens no leitor, fonte e espaçamento, acessibilidade (botões grandes, canhoto, uma mão, vibração, som de página, sem animações, alto contraste, modo simples), prática (meditação, sino sintetizado, respiração guiada, mantras, altar e vela virtuais, tiragens salvas, sincronicidades, gratidão, datas de poder, horas planetárias aproximadas e checklist de ritual), organização (estantes inteligentes, séries e volumes faltando, nunca abertos, abandono com motivo, retrospectiva, espaço por livro e QR gerado no aparelho que abre o livro na página), lombada virtual, ex-libris, cores pela hora e estação, estatísticas por tradição, autor pelo nome do arquivo e hora do dia, previsão de terminar e livro esquecido.
