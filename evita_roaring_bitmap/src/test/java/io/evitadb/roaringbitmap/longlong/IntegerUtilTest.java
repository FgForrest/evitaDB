package io.evitadb.roaringbitmap.longlong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Regression tests for {@link IntegerUtil}, verifying big-endian byte conversion, single-byte
 * mutation and byte-wise left shifting of 32-bit values. Ported from the upstream RoaringBitmap
 * test suite and retained as a regression guard for the vendored `io.evitadb.roaringbitmap`
 * module.
 */
@DisplayName("IntegerUtil")
public class IntegerUtilTest {

	@Test
	@DisplayName("toBDBytes puts the most significant byte first for positive and negative ints")
	public void testConvertIntToBytes() {
		assertArrayEquals(new byte[]{0, 0, 0, 1}, IntegerUtil.toBDBytes(1));
		assertArrayEquals(new byte[]{-1, -1, -1, -1}, IntegerUtil.toBDBytes(-1));
		assertArrayEquals(new byte[]{(byte) 0xAA, (byte) 0xBB, 0x0C, 0x0D}, IntegerUtil.toBDBytes(0xAABB0C0D));
	}

	@Test
	@DisplayName("setByte replaces only the targeted byte lane")
	public void testSetByte() {
		for (int i = 0; i < 4; ++i) {
			int value = IntegerUtil.setByte(0x55555555, (byte) 0xAA, i);
			byte[] bytes = IntegerUtil.toBDBytes(value);
			for (int j = 0; j < 4; ++j) {
				byte expected = i == j ? (byte) 0xAA : (byte) 0x55;
				assertEquals(expected, bytes[j]);
			}
		}
	}

	@Test
	@DisplayName("shiftLeftFromSpecifiedPosition shifts bytes left from a start offset")
	public void testShiftLeftFromSpecifiedPosition() {
		assertEquals(0xBBCCDDDD, IntegerUtil.shiftLeftFromSpecifiedPosition(0xAABBCCDD, 0, 3));
		assertEquals(0xBBCCCCDD, IntegerUtil.shiftLeftFromSpecifiedPosition(0xAABBCCDD, 0, 2));
		assertEquals(0xBBBBCCDD, IntegerUtil.shiftLeftFromSpecifiedPosition(0xAABBCCDD, 0, 1));
		assertEquals(0xAABBCCDD, IntegerUtil.shiftLeftFromSpecifiedPosition(0xAABBCCDD, 0, 0));
		assertEquals(0xAACCDDDD, IntegerUtil.shiftLeftFromSpecifiedPosition(0xAABBCCDD, 1, 2));
		assertEquals(0xAACCCCDD, IntegerUtil.shiftLeftFromSpecifiedPosition(0xAABBCCDD, 1, 1));
		assertEquals(0xAABBCCDD, IntegerUtil.shiftLeftFromSpecifiedPosition(0xAABBCCDD, 1, 0));
		assertEquals(0xAABBDDDD, IntegerUtil.shiftLeftFromSpecifiedPosition(0xAABBCCDD, 2, 1));
		assertEquals(0xAABBCCDD, IntegerUtil.shiftLeftFromSpecifiedPosition(0xAABBCCDD, 2, 0));
		assertEquals(0xAABBCCDD, IntegerUtil.shiftLeftFromSpecifiedPosition(0xAABBCCDD, 3, 0));
	}
}
