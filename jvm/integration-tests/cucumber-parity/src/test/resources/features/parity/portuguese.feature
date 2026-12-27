# language: pt
Funcionalidade: Caixa em português

  Contexto:
    Dado um caixa com 4 moedas

  Cenário: Somar moedas
    Quando 1 moedas são somadas
    Então o caixa tem 5 moedas

  Esquema do Cenário: Somar <n> moedas
    Quando <n> moedas são somadas
    E o caixa tem <total> moedas

    Exemplos:
      | n | total |
      | 2 | 6     |
