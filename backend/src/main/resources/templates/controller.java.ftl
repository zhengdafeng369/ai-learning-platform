package ${package.Controller};

import com.ai.learning.framework.base.BaseController;
import com.ai.learning.framework.response.Result;
import ${package.Service}.${table.serviceName};
import ${package.Entity}.${entity};
import ${package.Parent}.dto.${entity}DTO;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/${entity?uncap_first}")
@Tag(name = "${table.comment!}")
public class ${table.controllerName} extends BaseController {

    private final ${table.serviceName}  ${entity?uncap_first}Service;

    /**
     * 新增
     */
    @PostMapping("/add")
    @Operation(summary = "新增")
    public Result<Void> add(
            @Validated
            @RequestBody ${entity}DTO dto){

        return success();
    }

    /**
     * 修改
     */
    @PostMapping("/update")
    @Operation(summary = "修改")
    public Result<Void> update(
            @Validated
            @RequestBody ${entity}DTO dto){

        return success();
    }

    /**
     * 详情
     */
    @GetMapping("/detail")
    @Operation(summary = "详情")
    public Result<${entity}> detail(Long id){

        return success(
                ${entity?uncap_first}Service.getById(id)
        );
    }

    /**
     * 删除
     */
    @PostMapping("/delete")
    @Operation(summary = "删除")
    public Result<Void> delete(Long id){

        ${entity?uncap_first}Service.removeById(id);

        return success();
    }

}