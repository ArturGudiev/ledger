package com.ledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;

import com.ledger.dto.CreateWalletRequest;
import com.ledger.dto.ExchangeRateUpdateRequest;
import com.ledger.dto.TransferDto;
import com.ledger.dto.TransferRequest;
import com.ledger.dto.WalletDto;
import com.ledger.exception.InsufficientFundsException;
import com.ledger.model.LedgerEntry.EntryType;
import com.ledger.model.User;
import com.ledger.model.User.Role;
import com.ledger.model.User.UserStatus;
import com.ledger.model.Wallet;
import com.ledger.repository.TransferRepository;
import com.ledger.repository.UserRepository;
import com.ledger.support.IntegrationTestConfig;

@SpringBootTest
@Import(IntegrationTestConfig.class)
class TransferIntegrationTest {

  private static final int MONEY_SCALE = 8;

  @Autowired
  private UserRepository userRepository;
  @Autowired
  private WalletService walletService;
  @Autowired
  private TransferService transferService;
  @Autowired
  private LedgerService ledgerService;
  @Autowired
  private ExchangeRateService exchangeRateService;
  @Autowired
  private IdempotencyService idempotencyService;
  @Autowired
  private TransferRepository transferRepository;

  private User sender;
  private User recipient;

  @BeforeEach
  void setUp() {
    sender = createUser("sender-" + UUID.randomUUID() + "@ledger.test");
    recipient = createUser("recipient-" + UUID.randomUUID() + "@ledger.test");
  }

  @Test
  void transfersFundsBetweenWallets() {
    WalletDto from = walletService.create(sender.getId(), new CreateWalletRequest("USD"));
    WalletDto to = walletService.create(recipient.getId(), new CreateWalletRequest("USD"));
    credit(sender, from.id(), "100.00");

    TransferDto transfer = transferService.transfer(
        sender,
        new TransferRequest(from.id(), to.id(), new BigDecimal("40.00"))
    );

    assertThat(transfer.status()).isEqualTo("COMPLETED");
    assertThat(transfer.amount()).isEqualByComparingTo("40.00");
    assertThat(walletService.get(sender.getId(), from.id()).balance()).isEqualByComparingTo("60.00");
    assertThat(walletService.get(recipient.getId(), to.id()).balance()).isEqualByComparingTo("40.00");
  }

  @Test
  void sameIdempotencyKeyReturnsSameResultAndDoesNotDoubleSpend() {
    ensureEurRate();
    WalletDto from = walletService.create(sender.getId(), new CreateWalletRequest("USD"));
    WalletDto to = walletService.create(sender.getId(), new CreateWalletRequest("EUR"));
    credit(sender, from.id(), "100.00");

    String idempotencyKey = "transfer-" + UUID.randomUUID();
    TransferRequest request = new TransferRequest(from.id(), to.id(), new BigDecimal("25.00"));
    AtomicInteger executions = new AtomicInteger();

    ResponseEntity<?> first = idempotencyService.execute(sender.getId(), idempotencyKey, () -> {
      executions.incrementAndGet();
      return ResponseEntity.ok(transferService.transfer(sender, request));
    });
    ResponseEntity<?> second = idempotencyService.execute(sender.getId(), idempotencyKey, () -> {
      executions.incrementAndGet();
      return ResponseEntity.ok(transferService.transfer(sender, request));
    });

    TransferDto firstTransfer = (TransferDto) first.getBody();
    assertThat(executions.get()).isEqualTo(1);
    assertThat(first.getStatusCode().is2xxSuccessful()).isTrue();
    assertThat(second.getStatusCode().is2xxSuccessful()).isTrue();
    assertThat(firstTransfer).isNotNull();
    assertThat(second.getBody().toString()).contains(String.valueOf(firstTransfer.id()));
    assertThat(transferRepository.findByUserIdOrderByCreatedAtDesc(sender.getId())).hasSize(1);
    assertThat(walletService.get(sender.getId(), from.id()).balance()).isEqualByComparingTo("75.00");
  }

  @Test
  void crossCurrencyTransferUsesConfiguredExchangeRate() {
    exchangeRateService.upsert(new ExchangeRateUpdateRequest(
        new BigDecimal("0.850000000000"),
        "USD",
        "EUR"
    ));

    WalletDto usd = walletService.create(sender.getId(), new CreateWalletRequest("USD"));
    WalletDto eur = walletService.create(sender.getId(), new CreateWalletRequest("EUR"));
    credit(sender, usd.id(), "100.00");

    TransferDto transfer = transferService.transfer(
        sender,
        new TransferRequest(usd.id(), eur.id(), new BigDecimal("50.00"))
    );

    BigDecimal expectedEur = expectedConverted("50.00", new BigDecimal("0.85"));
    assertThat(transfer.fxRate()).isEqualByComparingTo("0.85");
    assertThat(transfer.convertedAmount()).isEqualByComparingTo(expectedEur);
    assertThat(walletService.get(sender.getId(), usd.id()).balance()).isEqualByComparingTo("50.00");
    assertThat(walletService.get(sender.getId(), eur.id()).balance()).isEqualByComparingTo(expectedEur);
  }

  @Test
  void transferMoreThanBalanceThrowsInsufficientFunds() {
    WalletDto from = walletService.create(sender.getId(), new CreateWalletRequest("USD"));
    WalletDto to = walletService.create(recipient.getId(), new CreateWalletRequest("USD"));
    credit(sender, from.id(), "10.00");

    assertThatThrownBy(() -> transferService.transfer(
        sender,
        new TransferRequest(from.id(), to.id(), new BigDecimal("50.00"))
    ))
        .isInstanceOf(InsufficientFundsException.class)
        .hasMessageContaining("Insufficient funds");

    assertThat(walletService.get(sender.getId(), from.id()).balance()).isEqualByComparingTo("10.00");
    assertThat(walletService.get(recipient.getId(), to.id()).balance()).isEqualByComparingTo("0");
    assertThat(transferRepository.findByUserIdOrderByCreatedAtDesc(sender.getId())).isEmpty();
  }

  private void ensureEurRate() {
    exchangeRateService.upsert(new ExchangeRateUpdateRequest(
        new BigDecimal("0.900000000000"),
        "USD",
        "EUR"
    ));
  }

  private void credit(User owner, Long walletId, String amount) {
    Wallet wallet = walletService.findOwned(owner.getId(), walletId);
    ledgerService.post(
        wallet,
        EntryType.CREDIT,
        new BigDecimal(amount),
        "test top-up",
        "test-topup:" + walletId + ":" + UUID.randomUUID()
    );
  }

  private User createUser(String email) {
    User created = new User();
    created.setEmail(email);
    created.setPasswordHash("hash");
    created.setFirstName("Test");
    created.setLastName("User");
    created.setRole(Role.USER);
    created.setStatus(UserStatus.ACTIVE);
    return userRepository.save(created);
  }

  private static BigDecimal expectedConverted(String amount, BigDecimal fxRate) {
    return new BigDecimal(amount)
        .multiply(fxRate)
        .setScale(MONEY_SCALE, RoundingMode.HALF_EVEN);
  }
}
