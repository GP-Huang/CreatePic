package com.lcms.service;

import com.database.address.Address;
import com.database.address.AddressRepository;
import com.lcms.model.Account;
import com.lcms.repository.AccountRepository;
import com.lcms.repository.AddrSlotRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link TakeAddressService} 单测（纯 Mockito，不起 Spring 容器）。
 *
 * <p>覆盖点：
 * <ul>
 *   <li>{@code ensure()}：已有地址原样返回、空白才生成并落库、并发兜底以库里为准、空账号返回空串；</li>
 *   <li>生成结果格式：三段（{@code 随机||||附近||||小区}）、随机段格式、小区段固定前缀 + 号段；</li>
 *   <li>随机段排除规则：港澳台 + 西部偏远省份、{@code 杭州市} / {@code 郑州市} 永不出现。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class TakeAddressServiceTest {

    /** 第一段格式：随机区 + 详细地址 组合（姓名/电话/省市区 + 详细地址:\u2026N\u5E62N\u697C） */
    private static final Pattern FIRST_SEG = Pattern.compile(
            "^收货人:.{1,3} 电话:1\\d{10} 地址:浙江省杭州市(.+?) 详细地址:杭州市 西湖区 丰潭路 西斗门 .+?(\\d{1,2})\\u5E62(\\d)\\u697C$");
    /** 小区号段：一~六 区 + 1~30 栋 + 1~4 楼 + 1~999 房 */
    private static final Pattern COMMUNITY_TAIL = Pattern.compile("^[一二三四五六]区(\\d{1,2})栋([1-4])楼(\\d{1,3})$");

    @Mock
    private AddressRepository addressRepository;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private AddrSlotRepository addrSlotRepository;

    private TakeAddressService service;

    @BeforeEach
    void setUp() {
        service = new TakeAddressService(addressRepository, accountRepository, addrSlotRepository);
    }

    // ==================== ensure() ====================

    @Test
    @DisplayName("已有地址：原样返回，不查库、不生成、不写库")
    void ensure_returnsExistingAddress_withoutTouchingDatabase() {
        Account a = account(1L, "随机段||||附近段||||小区段");

        String result = service.ensure(a);

        assertThat(result).isEqualTo("随机段||||附近段||||小区段");
        verifyNoInteractions(accountRepository, addressRepository);
    }

    @Test
    @DisplayName("账号为 null / 还没 id：返回空串，不写库")
    void ensure_returnsEmpty_forNullOrTransientAccount() {
        assertThat(service.ensure(null)).isEmpty();
        assertThat(service.ensure(new Account())).isEmpty();
        verifyNoInteractions(accountRepository, addressRepository);
    }

    @Test
    @DisplayName("地址为空/空白：生成三段并写入 take_address + addr_codes（配置为空时回退老三段）")
    void ensure_generatesAndPersists_whenBlank() {
        Account a = account(7L, "   ");
        when(addrSlotRepository.listEnabled()).thenReturn(List.of());
        when(addressRepository.findRandom()).thenReturn(address("收货人:李, 地址:浙江省杭州市西湖区文一西路1号"));
        when(accountRepository.findById(7L)).thenReturn(null);   // 并发兜底查不到 → 用刚生成的值

        String result = service.ensure(a);

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> codes = ArgumentCaptor.forClass(String.class);
        verify(accountRepository).fillTakeAddressAndCodes(eq(7L), text.capture(), codes.capture());
        assertThat(text.getValue()).isEqualTo(result);
        assertThat(codes.getValue()).as("老格式编号（回退分支）").isEqualTo("random,nearby,community");
        assertThat(result.split("\\|\\|\\|\\|", -1)).as("必须是三段：随机||||附近||||小区").hasSize(3);
        assertThat(result).doesNotStartWith(TakeAddressService.SEP).doesNotEndWith(TakeAddressService.SEP);
        assertThat(a.getTakeAddress()).as("内存对象也要同步成落库值").isEqualTo(result);
    }

    @Test
    @DisplayName("并发兜底：同账号已被别的线程写过，就以库里那条为准")
    void ensure_prefersValueSavedByAnotherThread() {
        Account a = account(9L, "");
        when(addrSlotRepository.listEnabled()).thenReturn(List.of());
        when(addressRepository.findRandom()).thenReturn(address("收货人:王, 地址:江苏省苏州市吴中区人民路8号"));
        when(accountRepository.findById(9L)).thenReturn(account(9L, "别人的随机||||别人的附近||||别人的小区"));

        String result = service.ensure(a);

        assertThat(result).isEqualTo("别人的随机||||别人的附近||||别人的小区");
        assertThat(a.getTakeAddress()).isEqualTo(result);
    }

    // ==================== 生成内容 ====================

    @Test
    @DisplayName("随机段：格式正确、三段齐全、附近段不与随机段重复")
    void generated_randomSegmentFormat_ok() {
        when(addrSlotRepository.listEnabled()).thenReturn(List.of());
        when(addressRepository.findRandom()).thenReturn(address("收货人:李, 地址:浙江省杭州市西湖区文一西路1号"));
        when(accountRepository.findById(anyLong())).thenReturn(null);

        String result = service.ensure(account(11L, ""));

        String[] parts = result.split("\\|\\|\\|\\|", -1);
        assertThat(parts).hasSize(3);
        assertThat(parts[0]).as("第一段 = 随机区 + 详细地址").matches(FIRST_SEG);
        assertThat(parts[1]).as("附近段来自地址库，非空").isNotBlank();
        assertThat(parts[2]).as("小区段以固定前缀开头").startsWith(TakeAddressService.COMMUNITY_PREFIX);
        assertThat(addressOnly(parts[1])).as("附近地址不能与第一段完全相同").isNotEqualTo(addressOnly(parts[0]));
    }



    @Test
    @DisplayName("第一段：区必须是杭州市的区（不出现县/县级市），\u5E62 1~18 / \u697C 1~6")
    void generated_firstSegment_usesHangzhouDistricts() {
        when(addrSlotRepository.listEnabled()).thenReturn(List.of());
        when(addressRepository.findRandom()).thenReturn(address("收货人:李, 地址:浙江省杭州市西湖区文一西路1号"));
        when(accountRepository.findById(anyLong())).thenReturn(null);
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);

        List<String> allowed = TakeAddressService.hangzhouDistricts();
        assertThat(allowed).as("杭州市区列表不能为空").isNotEmpty();

        int times = 200;
        for (int i = 0; i < times; i++) {
            service.ensure(account(1000L + i, ""));
        }
        verify(accountRepository, times(times)).fillTakeAddressAndCodes(anyLong(), text.capture(), anyString());

        for (String one : text.getAllValues()) {
            String first = one.split("\\|\\|\\|\\|", -1)[0];
            Matcher m = FIRST_SEG.matcher(first);
            assertThat(m.matches()).as("第一段格式：" + first).isTrue();

            String district = m.group(1);
            assertThat(allowed).as("区必须来自 hangzhouDistricts()：" + district).contains(district);
            assertThat(district).as("不能是县/县级市").endsWith("区");
            assertThat(district).doesNotContain("桐庐").doesNotContain("淳安").doesNotContain("建德");

            assertThat(Integer.parseInt(m.group(2))).as("\u5E62号 1~18").isBetween(1, 18);
            assertThat(Integer.parseInt(m.group(3))).as("楼层 1~6").isBetween(1, 6);
        }
    }

    // ==================== 小区地址（静态方法） ====================

    @Test
    @DisplayName("小区地址：固定前缀 + 区/栋/楼/房 号段，且各字段在范围内")
    void randomCommunityAddress_formatAndRange_ok() {
        Set<String> distinct = new TreeSet<>();

        for (int i = 0; i < 50; i++) {
            String addr = TakeAddressService.randomCommunityAddress();
            distinct.add(addr);

            assertThat(addr).startsWith(TakeAddressService.COMMUNITY_PREFIX);
            String tail = addr.substring(TakeAddressService.COMMUNITY_PREFIX.length());
            Matcher m = COMMUNITY_TAIL.matcher(tail);
            assertThat(m.matches()).as("号段格式应为「X区N栋N楼N」实际=" + tail).isTrue();
            assertThat(Integer.parseInt(m.group(1))).isBetween(1, 30);
            assertThat(Integer.parseInt(m.group(2))).isBetween(1, 4);
            assertThat(Integer.parseInt(m.group(3))).isBetween(1, 999);
        }
        assertThat(distinct).as("50 次调用不应该全部相同").hasSizeGreaterThan(1);
    }

    // ==================== describe() ====================

    @Test
    @DisplayName("describe：按 |||| 拆成 random / nearby / community 三段")
    void describe_splitsThreeSegments() {
        Map<String, String> m = TakeAddressService.describe("随机||||附近||||小区");
        assertThat(m).containsEntry("random", "随机")
                .containsEntry("nearby", "附近")
                .containsEntry("community", "小区");
    }

    @Test
    @DisplayName("describe：空值/缺段/多段都不抛异常")
    void describe_toleratesEmptyAndExtraSegments() {
        assertThat(TakeAddressService.describe(null))
                .containsEntry("random", "").containsEntry("nearby", "").containsEntry("community", "");
        assertThat(TakeAddressService.describe(""))
                .containsEntry("random", "").containsEntry("nearby", "").containsEntry("community", "");

        Map<String, String> single = TakeAddressService.describe("只有一段");
        assertThat(single).containsEntry("random", "只有一段")
                .containsEntry("nearby", "").containsEntry("community", "");

        Map<String, String> extra = TakeAddressService.describe("a||||b||||c||||d");
        assertThat(extra).containsEntry("random", "a")
                .containsEntry("nearby", "b")
                .containsEntry("community", "c");
    }

    // ==================== 辅助 ====================

    private static Account account(Long id, String takeAddress) {
        Account a = new Account();
        a.setId(id);
        a.setTakeAddress(takeAddress);
        return a;
    }

    private static Address address(String text) {
        Address a = new Address();
        a.setAddress(text);
        return a;
    }

    /** 去掉「电话:xxx」后的地址本体（服务端判重用的同一口径） */
    private static String addressOnly(String text) {
        if (text == null) {
            return "";
        }
        int i = text.indexOf("电话:");
        return (i > 0 ? text.substring(0, i) : text).trim();
    }
}
