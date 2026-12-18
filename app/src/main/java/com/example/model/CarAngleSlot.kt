package com.example.model

enum class CarAngleSlot(
  val degrees: Int,
  val shortLabel: String,
  val fullLabel: String,
  val isRequired: Boolean,
  val guidanceHint: String,
) {
  FRONT(0, "0° Front", "Front Bumper (0°)", true, "Center grille & headlights inside frame"),
  FRONT_LEFT(45, "45° F-L", "Front-Left Quarter (45°)", false, "Show front corner + driver flank"),
  LEFT(90, "90° Left", "Left Profile (90°)", true, "Align wheels on horizon line"),
  REAR_LEFT(135, "135° R-L", "Rear-Left Quarter (135°)", false, "Show tail corner + driver flank"),
  REAR(180, "180° Rear", "Rear View (180°)", true, "Center taillights & rear diffuser"),
  REAR_RIGHT(225, "225° R-R", "Rear-Right Quarter (225°)", false, "Show tail corner + passenger flank"),
  RIGHT(270, "270° Right", "Right Profile (270°)", true, "Align wheels on horizon line"),
  FRONT_RIGHT(315, "315° F-R", "Front-Right Quarter (315°)", false, "Show front corner + passenger flank");

  companion object {
    val requiredSlots: List<CarAngleSlot> = entries.filter { it.isRequired }
  }
}

data class CapturedAngleImage(
  val slot: CarAngleSlot,
  val filePath: String,
  val width: Int,
  val height: Int,
  val sizeKb: Int,
  val meanLuma: Int,
  val glareReducedPercent: Int,
  val croppedToSubject: Boolean,
  val timestampMs: Long = System.currentTimeMillis(),
)
