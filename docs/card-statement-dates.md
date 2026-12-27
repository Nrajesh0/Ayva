# Payment estimates from Indian credit card statements

A printed due date takes priority. The editor offers an estimate only when a user chooses the statement option and accepts a calendar-day gap. The bank can change dates. Ayva never adds late-fee grace days or counts from the purchase date.

| Issuer | Evidence and how Ayva uses it |
| --- | --- |
| [Axis Bank](https://www.axis.bank.in/docs/default-source/default-document-library/mitc-credit-cards.pdf?sfvrsn=aba4dce4_39) | The billing-cycle section gives 20 days after billing subject to payment of dues. Suggest 20. |
| [SBI Card](https://www.sbicard.com/en/most-important-terms-and-conditions.page) | The worked examples state 20 days from the statement date. Use 20 as an example only. |
| [ICICI Bank](https://www.icicibank.com/managed-assets/docs/personal/cards/mitc_cc.pdf) | The interest-free period illustration ends the statement period on 15 May 2025 with payment due 2 June 2025. That is an 18-day gap. The 20 days in the example start at a purchase on 14 May, so they do not describe the billing gap. |
| [IDFC FIRST](https://www.idfcfirst.bank.in/content/dam/idfcfirstbank/pdf/credit-card/MITC-Document-Customer.pdf) | The Payment Due Date section gives 15 to 20 days depending on repayment history and issuer discretion. Start at 15 to remind early. |
| [American Express India](https://www.americanexpress.com/content/dam/amex/in/legal/mitc/Lending_MITC_English.pdf) | The lending terms vary with previous payment behaviour. The examples also use different counting conventions. Require a user-entered gap. |
| Other issuers and special plans | No verified general rule. Enter the actual due date or a gap based on a previous statement. |

The [RBI directions](https://www.rbi.org.in/Scripts/NotificationUser.aspx?Id=12300&Mode=0) require sufficient time for payment. They do not set a universal payment date. Recheck issuer terms before changing suggestions.

## Calendar and storage

The first due date is saved in the existing start field. The optional statementDays field stores the elapsed calendar days after generation. Subtracting that interval recovers the original statement date. Each monthly occurrence adds months to that original anchor, clips to the last valid day, then adds the payment interval. A change to one cycle takes precedence for that cycle only. Existing records without this field keep their original schedule.

A bill generated on 31 January with a 20-day interval is due on 20 February. Its next statement falls on 28 or 29 February and payment is due on 20 March. The next statement returns to 31 March.
