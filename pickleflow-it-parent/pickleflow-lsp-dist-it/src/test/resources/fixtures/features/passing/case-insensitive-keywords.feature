# extended: true
@Smoke
feature: Case Insensitive Shop

  background:
    given a stocked item SKU-1

  rule: Lowercase And Mixed Case

    scenario: Lowercase Steps
      when the customer buys SKU-1
      and the order payload is:
        """json
        {"sku": "SKU-1"}
        """
      then the order is confirmed
      but the receipt includes SKU-1

    sCeNaRiO oUtLiNe: Mixed Case Outline
      given a stocked item <sku>
      then the receipt includes <sku>

      examples:
        | sku   |
        | SKU-2 |
