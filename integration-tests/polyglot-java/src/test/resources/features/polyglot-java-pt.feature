# language: pt
Funcionalidade: Indexação Poliglota em Java

  Cenário: Passos em português funcionam com ASM e Jandex
    Dado a Java wallet with 10.00 BRL
    Quando Java adds 1 items with tax 0.05 and big 12345678901234567890
    Então the Java wallet holds 10.00 BRL and 1 items
