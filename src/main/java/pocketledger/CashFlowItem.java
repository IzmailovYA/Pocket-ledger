package pocketledger;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
  Неизменяемая запись (record) о движении денежных средств.

  @param incoming флаг направления: true — поступление (доход), false — списание (расход)
  @param article  название статьи или категории (например, "Зарплата", "Продукты")
  @param volume   сумма операции
  @param remark   дополнительный комментарий к операции
  @param stamp    точная дата и время фиксации операции
 */
public record CashFlowItem(
        boolean incoming,
        String article,
        double volume,
        String remark,
        LocalDateTime stamp
) {
    // Упрощённый конструктор для создания новой операции в текущий момент времени.

    public CashFlowItem(boolean incoming, String article, double volume, String remark) {
        this(incoming, article, volume, remark == null ? "" : remark, LocalDateTime.now());
    }

    // Возвращает отформатированную строку даты и времени для удобного отображения.

    public String prettyStamp() {
        return stamp.format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"));
    }
}
