package com.enterprise.openfinance.aisconsent.infrastructure.rest.dto;

import com.enterprise.openfinance.aisconsent.domain.model.AisAccount;
import com.enterprise.openfinance.aisconsent.domain.model.AisBalance;
import com.enterprise.openfinance.aisconsent.domain.model.AisTransaction;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;

public final class AisReadResponses {

    private AisReadResponses() {
    }

    public record AccountListResponse(
            @JsonProperty("Data") Data data,
            @JsonProperty("Links") Links links,
            @JsonProperty("Meta") Meta meta
    ) {
        public static AccountListResponse from(List<AisAccount> accounts, String selfLink) {
            List<AccountItem> items = accounts.stream()
                    .map(a -> new AccountItem(
                            a.accountId(),
                            a.schemeName(),
                            a.identification(),
                            a.accountName(),
                            a.accountType(),
                            a.currency(),
                            a.status()
                    ))
                    .toList();
            return new AccountListResponse(new Data(items), new Links(selfLink), new Meta(items.size()));
        }

        public record Data(@JsonProperty("Account") List<AccountItem> account) {
        }

        public record AccountItem(
                @JsonProperty("AccountId") String accountId,
                @JsonProperty("SchemeName") String schemeName,
                @JsonProperty("Identification") String identification,
                @JsonProperty("Name") String name,
                @JsonProperty("Type") String type,
                @JsonProperty("Currency") String currency,
                @JsonProperty("Status") String status
        ) {
        }

        public record Links(@JsonProperty("Self") String self) {
        }

        public record Meta(@JsonProperty("TotalRecords") int totalRecords) {
        }
    }

    public record BalanceResponse(
            @JsonProperty("Data") Data data
    ) {
        public static BalanceResponse from(List<AisBalance> balances) {
            List<BalanceItem> items = balances.stream()
                    .map(b -> new BalanceItem(
                            b.accountId(),
                            b.balanceType(),
                            new Amount(b.amount().toPlainString(), b.currency()),
                            b.creditDebitIndicator(),
                            b.reportedAt()
                    ))
                    .toList();
            return new BalanceResponse(new Data(items));
        }

        public record Data(@JsonProperty("Balance") List<BalanceItem> balance) {
        }

        public record BalanceItem(
                @JsonProperty("AccountId") String accountId,
                @JsonProperty("BalanceType") String balanceType,
                @JsonProperty("Amount") Amount amount,
                @JsonProperty("CreditDebitIndicator") String creditDebitIndicator,
                @JsonProperty("DateTime") Instant dateTime
        ) {
        }
    }

    public record TransactionResponse(
            @JsonProperty("Data") Data data
    ) {
        public static TransactionResponse from(List<AisTransaction> txs) {
            List<TransactionItem> items = txs.stream()
                    .map(t -> new TransactionItem(
                            t.transactionId(),
                            t.accountId(),
                            new Amount(t.amount().toPlainString(), t.currency()),
                            t.creditDebitIndicator(),
                            t.status(),
                            t.bookingDateTime(),
                            t.valueDateTime(),
                            new MerchantDetails(t.merchantName(), t.merchantCategoryCode()),
                            new RemittanceInformation(t.remittanceUnstructured())
                    ))
                    .toList();
            return new TransactionResponse(new Data(items));
        }

        public record Data(@JsonProperty("Transaction") List<TransactionItem> transaction) {
        }

        public record TransactionItem(
                @JsonProperty("TransactionId") String transactionId,
                @JsonProperty("AccountId") String accountId,
                @JsonProperty("Amount") Amount amount,
                @JsonProperty("CreditDebitIndicator") String creditDebitIndicator,
                @JsonProperty("Status") String status,
                @JsonProperty("BookingDateTime") Instant bookingDateTime,
                @JsonProperty("ValueDateTime") Instant valueDateTime,
                @JsonProperty("MerchantDetails") MerchantDetails merchantDetails,
                @JsonProperty("RemittanceInformation") RemittanceInformation remittanceInformation
        ) {
        }

        public record MerchantDetails(
                @JsonProperty("Name") String name,
                @JsonProperty("CategoryCode") String categoryCode
        ) {
        }

        public record RemittanceInformation(@JsonProperty("Unstructured") String unstructured) {
        }
    }

    public record Amount(
            @JsonProperty("Amount") String amount,
            @JsonProperty("Currency") String currency
    ) {
    }
}
