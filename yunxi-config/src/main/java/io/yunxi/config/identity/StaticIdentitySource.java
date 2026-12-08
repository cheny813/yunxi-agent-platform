package io.yunxi.config.identity;

import io.yunxi.definition.IdentityLink;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * 静态身份来源：从运维维护的 CSV 文件批量读取渠道身份绑定（列格式见
 * {@link IdentityLinkCsvReader}），是 {@link IdentitySource} SPI 的平台内建零依赖实现。
 *
 * <p>典型用途：管理员从 IdP / 通讯录系统导出绑定清单 CSV，交由导入端点批量写入共享真相源。
 * 每次导入都重读文件，通讯录更新后重导即可；文件缺失或不可读时 {@link #fetch()} fail-fast，
 * 不做部分导入。是否装配本来源由部署配置决定（未配置 CSV 路径即无该来源，导入端点无此选项）。</p>
 */
public final class StaticIdentitySource implements IdentitySource {

    /** 来源逻辑名，导入端点按名选择。 */
    private final String name;
    /** 绑定清单 CSV 路径。 */
    private final Path csvPath;

    /** 构造静态来源；名称与路径必须非空。 */
    public StaticIdentitySource(String name, Path csvPath) {
        this.name = Objects.requireNonNull(name, "name must not be null");
        this.csvPath = Objects.requireNonNull(csvPath, "csvPath must not be null");
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public List<IdentityLink> fetch() {
        return IdentityLinkCsvReader.read(csvPath);
    }
}
