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
