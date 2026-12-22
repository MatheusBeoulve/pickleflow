# language: pt
Funcionalidade: Comprar na livraria

  Cenário: Um leitor compra um romance
    Dado que a livraria vende "Dom Casmurro" por 39.90 BRL
    Quando adiciono 1 exemplares de "Dom Casmurro" ao carrinho
    Então o total do carrinho é 39.90 BRL
